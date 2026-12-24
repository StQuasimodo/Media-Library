import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { SCHEMA_VERSION } from '../electron/main/data/migrations';
import { AppError } from '../electron/main/errors';
import { BackupService } from '../electron/main/services/backup';
import { ImageCache, ImageCacheError } from '../electron/main/services/imageCache';
import { LibraryRefresh } from '../electron/main/services/libraryRefresh';
import { TmdbProvider } from '../electron/main/services/metadata/tmdb';
import { MetadataService } from '../electron/main/services/metadataService';
import { inferVideoName } from '../electron/main/services/quark/filename';
import { rankMatches } from '../electron/main/services/quark/matching';
import { inferResourceInfo } from '../electron/main/services/quark/resourceInfo';
import { QuarkSync } from '../electron/main/services/quark/sync';
import type { QuarkStatus } from '../src/shared/quark';
import type { Film, MetadataSearchOptions, MetadataSearchResult } from '../src/shared/types';
import { TestApp, candidate, pngFetch } from './helpers';

const PNG_BYTES = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
);

const EMPTY_LEGACY: QuarkStatus = {
  busy: false,
  folder: null,
  error: null,
  toolPath: null,
  recursive: true,
  autoRead: false,
  notices: [],
  inventory: null,
};

let app: TestApp;

beforeEach(() => {
  app = new TestApp({ fetchImpl: pngFetch() });
});

afterEach(() => {
  app.dispose();
});

describe('SQLite 与 Repository 层优化', () => {
  it('创建性能索引且保持数据库可正常查询', () => {
    const indexes = app.db
      .prepare(`SELECT name FROM sqlite_master WHERE type = 'index'`)
      .all()
      .map(row => String(row.name));
    expect(indexes).toContain('entries_rating_idx');
    expect(indexes).toContain('entries_watched_idx');
    expect(indexes).toContain('films_media_type_idx');
  });

  it('超过 1000 条记录时分批执行 IN 查询不触发参数上限，且专题预览图严格取前 4 张', () => {
    const topic = app.library.createCollection({ name: '超大专题' });
    const filmIds: string[] = [];
    const now = new Date().toISOString();

    app.db.transaction(() => {
      for (let i = 0; i < 1050; i++) {
        const filmId = `film-${String(i).padStart(4, '0')}`;
        const entryId = `entry-${String(i).padStart(4, '0')}`;
        const film: Film = {
          id: filmId,
          title: `测试作品 ${i}`,
          originalTitle: null,
          year: 2000 + (i % 25),
          overview: null,
          tagline: null,
          posterPath: i < 10 ? `poster/aa/${String(i).padStart(40, '0')}.jpg` : null,
          backdropPath: null,
          mediaType: i < 5 ? 'tv' : 'movie',
          runtime: 100,
          genres: ['剧情'],
          originalLanguage: 'zh',
          metadataSource: 'manual',
          externalId: null,
          metadataUpdatedAt: null,
          createdAt: now,
          updatedAt: now,
        };
        app.repo.insertFilm(film);
        app.repo.insertEntry({
          id: entryId,
          filmId,
          personalRating: i % 10,
          watchStatus: i % 2 === 0 ? 'watched' : 'want',
          collectedAt: now,
          watchedAt: i % 2 === 0 ? now : null,
          favoriteReason: null,
          personalReview: null,
          sortOrder: i,
          createdAt: now,
          updatedAt: now,
          film,
          collectionIds: [],
        });
        filmIds.push(filmId);
        app.library.addFilmToCollection(topic.id, entryId);
      }
    });

    const listed = app.repo.listEntries({});
    expect(listed).toHaveLength(1050);
    expect(listed[0].collectionIds).toContain(topic.id);

    const byIds = app.repo.listFilmsByIds(filmIds);
    expect(byIds.size).toBe(1050);

    const tvOnly = app.repo.listTvSnapshot();
    expect(tvOnly).toHaveLength(5);

    const collections = app.repo.listCollections();
    expect(collections).toHaveLength(1);
    expect(collections[0].filmCount).toBe(1050);
    expect(collections[0].previewPosterPaths).toHaveLength(4);
    expect(collections[0].previewPosterPaths[0]).toBe(`poster/aa/${'0'.repeat(40)}.jpg`);

    expect(app.repo.countCollections()).toBe(1);
    expect(app.repo.listCollectionsByIds([topic.id])).toHaveLength(1);
    expect(app.repo.listCollectionsByIds([])).toEqual([]);
  });

  it('备份导出复用轻量查询并完整导出条目、专题与归属关系', async () => {
    const added = await app.library.importCandidate(candidate({ externalId: '777', title: '导出测试片' }));
    const topic = app.library.createCollection({ name: '导出专题' });
    app.library.addFilmToCollection(topic.id, added.entry.id);

    const exportDir = join(app.dir, 'exports');
    const backup = new BackupService({
      dbFile: app.dbFile,
      backupDir: join(app.dir, 'backups'),
      schemaVersion: SCHEMA_VERSION,
      appVersion: '0.1.0-test',
      logger: app.logger,
      getDb: () => app.db,
      getRepo: () => app.repo,
      closeDb: () => app.db.close(),
      openDb: () => app.restart(),
    });

    const fullResult = backup.exportJson(exportDir);
    const full = JSON.parse(readFileSync(fullResult.path, 'utf8'));
    expect(full.films).toHaveLength(1);
    expect(full.collectionEntries).toHaveLength(1);
    expect(full.collections).toHaveLength(1);
    expect(full.collectionFilms).toHaveLength(1);

    const tvResult = backup.exportForTv(exportDir);
    const tv = JSON.parse(readFileSync(tvResult.path, 'utf8'));
    expect(tv.films).toHaveLength(1);
    expect(tv.collections).toHaveLength(1);
    expect(tv.collectionFilms).toHaveLength(1);
  });
});

describe('TMDB 缓存、搜索与关联剧集推断优化', () => {
  it('includePosters=false 时跳过额外的 /images 海报补充请求', async () => {
    const urls: string[] = [];
    const provider = new TmdbProvider({
      getConfig: () => ({ apiKey: 'test-key', language: 'zh-CN' }),
      hosts: ['https://tmdb.test/3'],
      fetchImpl: (async (input: string | URL | Request) => {
        const url = String(input);
        urls.push(url);
        return new Response(
          JSON.stringify({
            results: [
              { id: 101, media_type: 'movie', title: '盗梦空间', release_date: '2010-07-16', poster_path: '/a.jpg' },
              { id: 102, media_type: 'movie', title: '星际穿越', release_date: '2014-11-05', poster_path: '/b.jpg' },
            ],
          }),
          { status: 200, headers: { 'content-type': 'application/json' } },
        );
      }) as typeof fetch,
    });

    const results = await provider.search({ query: '盗梦空间', mediaType: 'movie', includePosters: false });
    expect(results).toHaveLength(2);
    expect(urls.some(u => u.includes('/images'))).toBe(false);
  });

  it('单次 /images 404 不触发全局熔断；429 携带合法 Retry-After 时自动重试一次', async () => {
    const urls: string[] = [];
    let rateLimitedOnce = false;
    const provider = new TmdbProvider({
      getConfig: () => ({ apiKey: 'test-key', language: 'zh-CN' }),
      hosts: ['https://tmdb.test/3'],
      fetchImpl: (async (input: string | URL | Request) => {
        const url = String(input);
        urls.push(url);
        if (url.includes('/movie/404/images')) {
          return new Response(JSON.stringify({ status_message: 'Not found' }), {
            status: 404,
            headers: { 'content-type': 'application/json' },
          });
        }
        if (url.includes('/movie/200/images')) {
          return new Response(
            JSON.stringify({
              posters: [{ file_path: '/zh.jpg', iso_639_1: 'zh', iso_3166_1: 'CN', vote_average: 8, vote_count: 10, width: 1000, height: 1500 }],
              backdrops: [],
            }),
            { status: 200, headers: { 'content-type': 'application/json' } },
          );
        }
        if (url.includes('/movie/429') && !rateLimitedOnce) {
          rateLimitedOnce = true;
          return new Response(JSON.stringify({ status_message: 'Too many requests' }), {
            status: 429,
            headers: { 'content-type': 'application/json', 'retry-after': '0.01' },
          });
        }
        return new Response(
          JSON.stringify({ id: 429, title: '限流恢复片', overview: '测试简介', release_date: '2024-01-01', genres: [] }),
          { status: 200, headers: { 'content-type': 'application/json' } },
        );
      }) as typeof fetch,
    });

    await expect(provider.artwork('404', 'movie')).rejects.toThrow();

    // Next item should still fetch /images (single 404 must not trip global circuit breaker).
    const ok = await provider.artwork('200', 'movie');
    expect(ok).toHaveLength(1);
    expect(urls.filter(u => u.includes('/movie/200/images'))).toHaveLength(1);

    // 429 with small Retry-After succeeds on single retry.
    const retried = await provider.getCandidate('429', 'movie');
    expect(retried.title).toBe('限流恢复片');
    expect(urls.filter(u => u.includes('/movie/429?'))).toHaveLength(2);
  });

  it('resolveRelatedTv 遇到单部电影 404 不中断其余电影的剧集关联推断，且不逐部扫描全库', async () => {
    await app.library.importCandidate(
      candidate({
        externalId: '900:season:1',
        mediaType: 'tv',
        title: '进击的巨人',
        originalTitle: 'Attack on Titan',
        year: 2013,
      }),
    );
    const missingMovie = await app.library.importCandidate(
      candidate({ externalId: '1001', mediaType: 'movie', title: '进击的巨人 失踪剧场版', year: 2015 }),
    );
    const validMovie = await app.library.importCandidate(
      candidate({ externalId: '1002', mediaType: 'movie', title: '进击的巨人 完结篇', year: 2024 }),
    );
    // Mark series as null so resolveSeries skips movieSeries lookup and exercises resolveRelatedTv directly.
    app.repo.updateFilm(missingMovie.film.id, { series: null });
    app.repo.updateFilm(validMovie.film.id, { series: null });

    const stubProvider = {
      configured: true,
      search: async () => [],
      getCandidate: async () => candidate(),
      movieSeries: async () => null,
      relationshipHints: async (externalId: string) => {
        if (externalId === '1001') throw new AppError('NOT_FOUND', 'TMDB 资料已移除。');
        return { cast: [1, 2, 3, 4, 5], creators: [10, 11], keywords: ['anime', 'titan'] };
      },
    } as unknown as TmdbProvider;

    const tvSnapSpy = vi.spyOn(app.repo, 'listTvSnapshot');
    const listAllSpy = vi.spyOn(app.repo, 'listAllFilms');
    const metadata = new MetadataService(stubProvider, app.repo, app.library);
    const result = await metadata.resolveSeries();

    expect(result.failed).toBe(1);
    expect(result.updated).toBe(1);
    // listAllFilms is called at most twice total (once in resolveSeries + once at start of resolveRelatedTv), never per movie.
    expect(listAllSpy.mock.calls.length).toBeLessThanOrEqual(2);
    expect(tvSnapSpy).toHaveBeenCalled();
    expect(app.repo.getFilm(validMovie.film.id)?.series?.relatedTv?.tvId).toBe('900');
  });

  it('LibraryRefresh 首部探针通过后并发刷新后续作品，且整批仅重置一次关联缓存', async () => {
    for (const id of ['1', '2', '3', '4', '5']) {
      await app.library.importCandidate(candidate({ externalId: id, title: `作品${id}`, posterUrl: null, backdropUrl: null }));
    }

    let inFlight = 0;
    let maxInFlight = 0;
    let clearCalls = 0;

    const provider = {
      configured: true,
      search: async () => [],
      clearRelationshipHints: () => {
        clearCalls += 1;
      },
      getCandidate: async (id: string) => {
        inFlight += 1;
        maxInFlight = Math.max(maxInFlight, inFlight);
        await new Promise(resolve => setTimeout(resolve, 25));
        inFlight -= 1;
        return candidate({ externalId: id, title: `刷新${id}`, posterUrl: null, backdropUrl: null });
      },
    } as unknown as TmdbProvider;

    const metadata = new MetadataService(provider, app.repo, app.library);
    const sync = new QuarkSync(() => ({ db: app.db, repo: app.repo, library: app.library, metadata }));
    const refresh = new LibraryRefresh(
      () => ({ repo: app.repo, metadata }),
      sync,
      { status: () => EMPTY_LEGACY, scan: async () => EMPTY_LEGACY, cancel: () => {} },
    );

    refresh.start();
    const result = await refresh.wait();
    expect(result).toMatchObject({ updated: 5, failed: 0, skipped: 0, busy: false });
    expect(maxInFlight).toBeGreaterThan(1);
    expect(maxInFlight).toBeLessThanOrEqual(3);
    // Once before batch + once after batch, not per film (which would be 5+).
    expect(clearCalls).toBe(2);
  });
});

describe('夸克匹配、解析缓存与同步清理优化', () => {
  it('rankMatches 对相近片名与 ±1 年份提供更优排序，同时保持高置信度严格规则', () => {
    const results: MetadataSearchResult[] = [
      { source: 'tmdb', externalId: '1', mediaType: 'movie', title: '完全无关影片', originalTitle: null, year: 2020, overview: null, posterUrl: null, popularity: 400 },
      { source: 'tmdb', externalId: '2', mediaType: 'movie', title: '流浪地球2 特别版', originalTitle: null, year: 2023, overview: null, posterUrl: null, popularity: 50 },
      { source: 'tmdb', externalId: '3', mediaType: 'movie', title: '流浪地球2', originalTitle: 'The Wandering Earth II', year: 2022, overview: null, posterUrl: null, popularity: 80 },
    ];

    const ranked = rankMatches(results, { title: '流浪地球2', year: 2023, mediaType: 'movie' });
    expect(ranked[0].externalId).toBe('3');
    expect(ranked[0].confidence).toBe('review');
    expect(ranked[1].externalId).toBe('2');
    expect(ranked[2].externalId).toBe('1');
  });

  it('目录级 memo 缓存保持 inferVideoName 与 inferResourceInfo 结果一致', () => {
    const nameMemo = new Map();
    const specMemo = new Map();
    const parents = ['夸克网盘/影视', '三体.2023.S01.2160p.WEB-DL.HEVC.DV.DDP5.1'];
    const files = ['S01E01.mkv', 'S01E02.mkv', 'S01E03.mkv'];

    for (const file of files) {
      expect(inferVideoName(file, parents, nameMemo)).toEqual(inferVideoName(file, parents));
      expect(inferResourceInfo(file, parents, specMemo)).toEqual(inferResourceInfo(file, parents));
    }
    expect(nameMemo.size).toBeGreaterThan(0);
    expect(specMemo.size).toBeGreaterThan(0);
  });

  it('QuarkSync 搜索时透传 includePosters=false，且重设连接仅清理未关联旧作用域冗余数据', async () => {
    const searchOptions: Array<MetadataSearchOptions | undefined> = [];
    const provider = {
      configured: true,
      search: async (options: MetadataSearchOptions) => {
        searchOptions.push(options);
        return [
          {
            source: 'tmdb',
            externalId: '555',
            mediaType: 'movie',
            title: '星际穿越',
            originalTitle: 'Interstellar',
            year: 2014,
            overview: null,
            posterUrl: null,
            popularity: 120,
          },
        ] satisfies MetadataSearchResult[];
      },
      getCandidate: async () => candidate({ externalId: '555', title: '星际穿越', year: 2014 }),
    } as unknown as TmdbProvider;

    const metadata = new MetadataService(provider, app.repo, app.library);
    const sync = new QuarkSync(() => ({ db: app.db, repo: app.repo, library: app.library, metadata }));
    const folder = { id: 'root', name: '电影', path: '夸克网盘/电影' };
    sync.bindReader({
      folder: id => (id === folder.id ? folder : null),
      ready: () => {},
      read: async () => [
        { id: 'f1', name: 'Interstellar.2014.2160p.mkv', directory: false, video: true, size: 1000 },
        { id: 'f2', name: 'Unlinked.Movie.2021.1080p.mkv', directory: false, video: true, size: 500 },
      ],
    });
    sync.configure(folder.id, false, false);
    await sync.scan();

    const groups = sync.status().groups;
    const linkedGroup = groups.find(g => g.examples.some(name => name.includes('Interstellar')))!;
    const unlinkedGroup = groups.find(g => g.examples.some(name => name.includes('Unlinked')))!;

    await sync.search(linkedGroup.key, linkedGroup.query);
    expect(searchOptions[0]?.includePosters).toBe(false);

    const film = await app.library.importCandidate(candidate({ externalId: '555', title: '星际穿越', year: 2014 }));
    sync.linkExisting(linkedGroup.key, film.film.id);
    // Keep one choice on the unlinked group before reset.
    await sync.search(unlinkedGroup.key, unlinkedGroup.query);

    sync.resetConnection();

    // Linked cloud file is preserved as inactive history; unlinked old-scope rows and old choices are pruned.
    const remainingFiles = app.db.prepare('SELECT file_id, film_id FROM quark_cloud_files').all();
    expect(remainingFiles).toHaveLength(1);
    expect(remainingFiles[0]).toMatchObject({ file_id: 'f1', film_id: film.film.id });
    const remainingChoices = app.db.prepare('SELECT COUNT(*) AS count FROM quark_match_choices').get() as { count: number };
    expect(remainingChoices.count).toBe(0);
  });
});

describe('ImageCache 流式限制、并发去重、原子写入与清理优化', () => {
  it('并发下载同一图片仅发起一次网络请求并返回一致路径', async () => {
    let fetchCount = 0;
    const cache = new ImageCache({
      root: join(app.dir, 'dedup-images'),
      fetchImpl: (async () => {
        fetchCount += 1;
        await new Promise(resolve => setTimeout(resolve, 20));
        return new Response(PNG_BYTES, { status: 200, headers: { 'content-type': 'image/png' } });
      }) as typeof fetch,
    });

    const url = 'https://image.tmdb.org/t/p/w500/concurrent.png';
    const [a, b, c] = await Promise.all([
      cache.store(url, 'poster'),
      cache.store(url, 'poster'),
      cache.store(url, 'poster'),
    ]);

    expect(fetchCount).toBe(1);
    expect(a).toBe(b);
    expect(b).toBe(c);
    expect(cache.resolveRelative(a)).not.toBeNull();
  });

  it('流式校验字节上限并在超限时提前中止读取', async () => {
    let chunksPulled = 0;
    const cache = new ImageCache({
      root: join(app.dir, 'stream-cap-images'),
      maxBytes: 100,
      fetchImpl: (async () => {
        const stream = new ReadableStream<Uint8Array>({
          pull(controller) {
            chunksPulled += 1;
            controller.enqueue(new Uint8Array(60));
            if (chunksPulled >= 10) controller.close();
          },
        });
        return new Response(stream, {
          status: 200,
          headers: { 'content-type': 'image/png' },
        });
      }) as typeof fetch,
    });

    await expect(cache.store('https://image.tmdb.org/t/p/w500/huge.png', 'poster')).rejects.toThrow(ImageCacheError);
    expect(chunksPulled).toBeLessThan(5);
  });

  it('storeSeason 原子复制且幂等，pruneUnused 清理孤立缓存并保留引用文件', async () => {
    const cache = new ImageCache({
      root: join(app.dir, 'prune-images'),
      fetchImpl: pngFetch(),
    });

    const keptPoster = await cache.store('https://image.tmdb.org/t/p/w500/keep.png', 'poster');
    const orphanPoster = await cache.store('https://image.tmdb.org/t/p/w500/orphan.png', 'poster');
    const seasonPath1 = await cache.storeSeason('https://image.tmdb.org/t/p/w1280/s1.png', '900:season:1', 'season');
    const seasonPath2 = await cache.storeSeason('https://image.tmdb.org/t/p/w1280/s1.png', '900:season:1', 'season');
    expect(seasonPath1).toBe(seasonPath2);

    // Non-cache file outside pattern must never be deleted.
    const userNote = join(cache.cacheRoot, 'poster', 'note.txt');
    mkdirSync(join(cache.cacheRoot, 'poster'), { recursive: true });
    writeFileSync(userNote, 'do not touch');

    const result = cache.pruneUnused([keptPoster, seasonPath1]);
    expect(result.removed).toBeGreaterThanOrEqual(1);
    expect(result.reclaimedBytes).toBeGreaterThan(0);
    expect(cache.resolveRelative(keptPoster)).not.toBeNull();
    expect(cache.resolveRelative(seasonPath1)).not.toBeNull();
    expect(cache.resolveRelative(orphanPoster)).toBeNull();
    expect(existsSync(userNote)).toBe(true);
  });
});
