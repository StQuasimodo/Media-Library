import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { createStudioCinemaApi, installStudioBridge } from '../src/studio/browserBridge';
import { STUDIO_SAMPLE_FILMS } from '../src/studio/fixtures';
import { StudioPreviewService } from '../src/studio/previewService';
import type { CollectionEntry, FilmCollection, FilmDetail, HomePayload } from '../src/shared/types';

describe('AI Studio 浏览器预览适配', () => {
  const services: StudioPreviewService[] = [];

  afterEach(() => {
    while (services.length > 0) {
      services.pop()?.dispose();
    }
  });

  async function createService(empty = false) {
    const service = await StudioPreviewService.create({ empty });
    services.push(service);
    return service;
  }

  it('样本库覆盖普通影片、系列电影、分季剧集、无图回退、宽幅背景与多种资源规格', async () => {
    const service = await createService();
    const home = (await service.dispatch('library:home')) as HomePayload;
    const all = (await service.dispatch('library:list', [{}])) as CollectionEntry[];
    const collections = (await service.dispatch('collections:list')) as FilmCollection[];

    expect(all.length).toBe(STUDIO_SAMPLE_FILMS.length);
    expect(home.featured?.film.title).toBe('盗梦空间');
    expect(home.featured?.film.backdropPath).toMatch(/^backdrop\//);
    expect(collections.length).toBe(3);

    // 缺失海报与背景图回退样本
    const noArt = all.find((item) => item.film.title === '没有剧照的电影');
    expect(noArt).toBeTruthy();
    expect(noArt?.film.posterPath).toBeNull();
    expect(noArt?.film.backdropPath).toBeNull();

    // 系列电影样本
    const matrixEntries = all.filter((item) => item.film.series?.key === 'tmdb:collection:2344');
    expect(matrixEntries.map((item) => item.film.series?.order).sort()).toEqual([1, 2]);

    // 分季电视剧样本与季级横图缓存路径
    const tvSeason1 = all.find((item) => item.film.externalId === '70523:season:1');
    const tvSeason2 = all.find((item) => item.film.externalId === '70523:season:2');
    expect(tvSeason1?.film.mediaType).toBe('tv');
    expect(tvSeason2?.film.mediaType).toBe('tv');
    expect(tvSeason1?.film.backdropPath).toMatch(/^backdrop\/season\/70523-1\//);
    expect(tvSeason2?.film.backdropPath).toMatch(/^backdrop\/season\/70523-2\//);

    // 手动分享资源与云端解析规格
    const inceptionDetail = (await service.dispatch('library:detail', [
      home.featured!.film.id,
    ])) as FilmDetail;
    expect(inceptionDetail.resources.length).toBeGreaterThanOrEqual(2);
    expect(inceptionDetail.cloudResources.length).toBe(1);
    expect(inceptionDetail.cloudResources[0].technical.resolution).toBe('2160p');

    // 图片缓存读取可用
    const cachedBackdrop = service.readImage(home.featured!.film.backdropPath!);
    expect(cachedBackdrop?.mime).toBe('image/jpeg');
    expect(cachedBackdrop?.data.byteLength).toBeGreaterThan(1000);
  });

  it('通过浏览器 CinemaApi 桥接支持筛选、手动建档、收藏编辑、专题与设置持久化', async () => {
    const service = await createService();
    const copied: string[] = [];

    const api = createStudioCinemaApi({
      fetchImpl: (async (_input: string | URL | Request, init?: RequestInit) => {
        const body = JSON.parse(String(init?.body ?? '{}')) as {
          channel: string;
          args: unknown[];
        };
        const result = await service.handleRpc(body.channel, body.args);
        return new Response(JSON.stringify(result), {
          status: 200,
          headers: { 'content-type': 'application/json' },
        });
      }) as typeof fetch,
      clipboardWrite: async (text) => {
        copied.push(text);
      },
    });

    const info = await api.app.info();
    expect(info.platform).toBe('studio-browser');
    expect(info.hasMetadataApiKey).toBe(false);
    expect(info.metadataCredentialState).toBe('missing');

    // 手动添加作品并编辑评分与状态
    const created = await api.library.createManual({
      title: '预览测试影片',
      year: 2024,
      overview: '通过 AI Studio 浏览器预览手动创建。',
      mediaType: 'movie',
      entry: { watchStatus: 'want' },
    });
    expect(created.film.title).toBe('预览测试影片');

    const updatedEntry = await api.library.updateEntry(created.entry.id, {
      watchStatus: 'watched',
      personalRating: 8.5,
      favoriteReason: '浏览器交互验证通过',
    });
    expect(updatedEntry.watchStatus).toBe('watched');
    expect(updatedEntry.personalRating).toBe(8.5);

    // 新建专题并加入作品
    const collection = await api.collections.create({
      name: '预览验证专题',
      description: '用于验证浏览器预览下的专题交互。',
    });
    const withFilm = await api.collections.addFilm(collection.id, created.entry.id);
    expect(withFilm.filmCount).toBe(1);

    // 筛选与设置更新
    const searchResult = await api.library.list({ search: '预览测试影片' });
    expect(searchResult.map((entry) => entry.film.id)).toEqual([created.film.id]);

    const nextSettings = await api.settings.update({ posterDensity: 'compact' });
    expect(nextSettings.settings.posterDensity).toBe('compact');

    // 复制文本通过桥接完成
    await api.resources.copy('demo-code');
    expect(copied).toEqual(['demo-code']);
  });

  it('原生桌面能力明确标识降级且不包含真实密钥或生产污染', async () => {
    const service = await createService();
    const api = createStudioCinemaApi({
      fetchImpl: (async (_input: string | URL | Request, init?: RequestInit) => {
        const body = JSON.parse(String(init?.body ?? '{}')) as {
          channel: string;
          args: unknown[];
        };
        const result = await service.handleRpc(body.channel, body.args);
        return new Response(JSON.stringify(result), {
          status: 200,
          headers: { 'content-type': 'application/json' },
        });
      }) as typeof fetch,
    });

    await expect(api.app.openFolder('data')).rejects.toThrow(/AI Studio 浏览器预览模式/);
    await expect(api.quarkWeb.connect()).rejects.toThrow(/AI Studio 浏览器预览模式/);
    await expect(api.updates.install()).rejects.toThrow(/AI Studio 浏览器预览模式/);
    await expect(api.metadata.search({ query: 'Inception', mediaType: 'movie' })).rejects.toThrow(
      /AI Studio 浏览器预览模式/,
    );

    const quarkStatus = await api.quarkWeb.status();
    expect(quarkStatus.state).toBe('unavailable');
    expect(quarkStatus.error).toContain('AI Studio 浏览器预览模式');

    // 校验生产配置隔离：正式 vite.config.ts 与 renderer 源码不得引用 studio 预览模块
    const viteConfig = readFileSync(join(process.cwd(), 'vite.config.ts'), 'utf8');
    const rendererMain = readFileSync(join(process.cwd(), 'src/renderer/main.tsx'), 'utf8');
    const rendererApi = readFileSync(join(process.cwd(), 'src/renderer/lib/api.ts'), 'utf8');
    expect(viteConfig).toContain("img-src 'self' data: mycinema: https://image.tmdb.org");
    expect(viteConfig).toContain("connect-src 'self'");
    expect(viteConfig).toContain('port: 5273');
    expect(rendererMain).not.toContain('studio');
    expect(rendererApi).not.toContain('studio');
  });

  it('installStudioBridge 不会覆盖已存在的 Electron preload window.cinema', () => {
    const existing = { marker: true } as unknown as Window['cinema'];
    const globalRef = globalThis as unknown as {
      cinema?: Window['cinema'];
      __MYCINEMA_IMAGE_BASE__?: string;
    };
    const prevCinema = globalRef.cinema;
    const prevBase = globalRef.__MYCINEMA_IMAGE_BASE__;
    try {
      globalRef.cinema = existing;
      const installed = installStudioBridge();
      expect(installed).toBe(existing);
    } finally {
      globalRef.cinema = prevCinema;
      globalRef.__MYCINEMA_IMAGE_BASE__ = prevBase;
    }
  });

  it('Android TV 浏览器预览模块独立收敛在 src/studio/tv 且支持与桌面预览切换', () => {
    const previewScript = readFileSync(join(process.cwd(), 'scripts/studio-preview.mjs'), 'utf8');
    const tvApp = readFileSync(join(process.cwd(), 'src/studio/tv/TvApp.tsx'), 'utf8');
    expect(previewScript).toContain('/src/studio/tv/tvEntry.tsx');
    expect(previewScript).toContain("mode === 'tv'");
    expect(tvApp).toContain('AI Studio 浏览器预览模式');
    expect(tvApp).toContain('/?mode=desktop');
  });
});
