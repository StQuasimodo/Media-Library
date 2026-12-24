import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { basename, join } from 'node:path';
import type { AppInfo } from '../shared/api';
import type { ArtworkChoice } from '../shared/artwork';
import type { LibraryRefreshStatus } from '../shared/libraryRefresh';
import type { QuarkStatus } from '../shared/quark';
import type { QuarkSyncStatus } from '../shared/quarkSync';
import type { QuarkWebStatus } from '../shared/quarkWeb';
import type {
  AppSettings,
  EntryPatch,
  FilmPatch,
  LibraryQuery,
  MediaType,
  MetadataCandidate,
  ResourceInput,
  SettingsState,
} from '../shared/types';
import { validateMirror, type UpdatePreferences, type UpdateStatus } from '../shared/updates';
import { openLibraryDatabase } from '../../electron/main/data/database';
import type { SqlDatabase } from '../../electron/main/data/driver';
import { LibraryRepository } from '../../electron/main/data/repository';
import { AppError, toSerializedError } from '../../electron/main/errors';
import { BackupService } from '../../electron/main/services/backup';
import { ImageCache } from '../../electron/main/services/imageCache';
import { LibraryService } from '../../electron/main/services/library';
import { Logger } from '../../electron/main/services/logger';
import { SyncRepository } from '../../electron/main/services/quark/syncRepository';
import {
  STUDIO_ARTWORK_ORIGIN,
  STUDIO_SAMPLE_COLLECTIONS,
  STUDIO_SAMPLE_FILMS,
  toMetadataCandidate,
} from './fixtures';

const STUDIO_DEGRADED_PREFIX = '[AI Studio 浏览器预览模式] ';

function readPackageVersion(repoRoot: string): string {
  try {
    const pkg = JSON.parse(readFileSync(join(repoRoot, 'package.json'), 'utf8')) as { version?: string };
    return pkg.version ?? '0.0.0-studio';
  } catch {
    return '0.0.0-studio';
  }
}

function createFixtureArtworkFetch(artworkDir: string): typeof fetch {
  return (async (input: string | URL | Request) => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url;
    if (!url.startsWith(`${STUDIO_ARTWORK_ORIGIN}/`)) {
      return new Response('Studio fixture fetch only serves local test artwork', { status: 403 });
    }
    const fileName = basename(new URL(url).pathname);
    const fullPath = join(artworkDir, fileName);
    if (!existsSync(fullPath)) {
      return new Response('Artwork fixture not found', { status: 404 });
    }
    const mime = fileName.endsWith('.png')
      ? 'image/png'
      : fileName.endsWith('.webp')
        ? 'image/webp'
        : 'image/jpeg';
    return new Response(readFileSync(fullPath), {
      status: 200,
      headers: { 'content-type': mime },
    });
  }) as typeof fetch;
}

export interface StudioPreviewServiceOptions {
  repoRoot?: string;
  empty?: boolean;
}

/**
 * Isolated preview backend for AI Studio browser development.
 *
 * Reuses the real SQLite database, LibraryRepository, LibraryService, ImageCache,
 * SyncRepository, and BackupService against a throwaway temporary directory so
 * real UI behavior is exercised without touching user data, Electron runtime, or
 * external accounts.
 */
export class StudioPreviewService {
  readonly profileDir: string;
  readonly dbFile: string;
  readonly backupsDir: string;
  readonly exportsDir: string;
  readonly imagesDir: string;
  readonly schemaVersion: number;
  readonly appVersion: string;
  readonly artworkDir: string;

  private db: SqlDatabase;
  private repo: LibraryRepository;
  private syncRepo: SyncRepository;
  private images: ImageCache;
  private logger: Logger;
  private library: LibraryService;
  private backup: BackupService;
  private updatePrefs: UpdatePreferences = { automatic: true, mirror: 'auto', preview: true };
  private disposed = false;

  private constructor(options: {
    profileDir: string;
    artworkDir: string;
    appVersion: string;
  }) {
    this.profileDir = options.profileDir;
    this.artworkDir = options.artworkDir;
    this.appVersion = options.appVersion;
    this.dbFile = join(this.profileDir, 'library.db');
    this.backupsDir = join(this.profileDir, 'backups');
    this.exportsDir = join(this.profileDir, 'exports');
    this.imagesDir = join(this.profileDir, 'images');
    mkdirSync(this.backupsDir, { recursive: true });
    mkdirSync(this.exportsDir, { recursive: true });

    this.logger = new Logger(join(this.profileDir, 'logs', 'studio-preview.log'));
    this.images = new ImageCache({
      root: this.imagesDir,
      fetchImpl: createFixtureArtworkFetch(this.artworkDir),
      timeoutMs: 5000,
    });

    const opened = openLibraryDatabase(this.dbFile);
    this.db = opened.db;
    this.schemaVersion = opened.schemaVersion;
    this.repo = new LibraryRepository(this.db);
    this.syncRepo = new SyncRepository(this.db);
    this.library = new LibraryService({
      repo: this.repo,
      images: this.images,
      onSecret: (secret) => this.logger.registerSecret(secret),
    });
    this.backup = new BackupService({
      dbFile: this.dbFile,
      backupDir: this.backupsDir,
      schemaVersion: this.schemaVersion,
      appVersion: this.appVersion,
      logger: this.logger,
      getDb: () => this.db,
      getRepo: () => this.repo,
      closeDb: () => this.db.close(),
      openDb: () => {
        const reopened = openLibraryDatabase(this.dbFile);
        this.db = reopened.db;
        this.repo = new LibraryRepository(this.db);
        this.syncRepo = new SyncRepository(this.db);
        this.library = new LibraryService({
          repo: this.repo,
          images: this.images,
          onSecret: (secret) => this.logger.registerSecret(secret),
        });
      },
    });
  }

  static async create(options: StudioPreviewServiceOptions = {}): Promise<StudioPreviewService> {
    const repoRoot = options.repoRoot ?? process.cwd();
    const profileDir = mkdtempSync(join(tmpdir(), 'my-cinema-studio-'));
    const artworkDir = join(repoRoot, 'tests', 'fixtures', 'frontend-artwork');
    const service = new StudioPreviewService({
      profileDir,
      artworkDir,
      appVersion: readPackageVersion(repoRoot),
    });
    if (!options.empty) {
      await service.seed();
    }
    return service;
  }

  private async seed(): Promise<void> {
    const byTitle = new Map<string, { filmId: string; entryId: string }>();
    const syncState = this.syncRepo.state();
    const syncRootId = 'studio-root-0';
    const syncAt = '2026-11-15T12:00:00.000Z';
    const allCloudFiles: Array<{
      id: string;
      parentId: string;
      name: string;
      path: string;
      title: string;
      year: number | null;
      season: number | null;
      episode: number | null;
      mediaType: 'movie' | 'tv';
      groupKey: string;
      size: number | null;
      technical: import('../shared/quarkResource').QuarkResourceInfo;
      filmId: string;
    }> = [];

    for (const fixture of STUDIO_SAMPLE_FILMS) {
      const candidate = toMetadataCandidate(fixture);
      const result = await this.library.importCandidate(candidate, fixture.entry);
      // Ensure TV season fixtures use season-scoped backdrop paths so backdropUrl() accepts them.
      if (fixture.mediaType === 'tv' && fixture.backdropFile && candidate.backdropUrl) {
        await this.library.selectArtwork(
          result.film.id,
          'backdrop',
          candidate.backdropUrl,
          false,
          fixture.backdropScope ?? 'season',
        );
      }
      byTitle.set(fixture.title, { filmId: result.film.id, entryId: result.entry.id });

      if (fixture.resources) {
        for (const resource of fixture.resources) {
          this.library.createResource({
            filmId: result.film.id,
            ...resource,
          });
        }
      }

      if (fixture.cloudFiles) {
        for (const file of fixture.cloudFiles) {
          const groupKey = `studio:${fixture.mediaType}:${fixture.externalId}`;
          allCloudFiles.push({
            id: file.fileId,
            parentId: syncRootId,
            name: file.name,
            path: file.path,
            title: fixture.title,
            year: fixture.year,
            season: file.season,
            episode: file.episode,
            mediaType: fixture.mediaType,
            groupKey,
            size: file.size,
            technical: file.technical,
            filmId: result.film.id,
          });
        }
      }
    }

    if (allCloudFiles.length > 0) {
      this.syncRepo.configure(
        { id: syncRootId, name: 'Studio样本影视库（只读演示）', path: '/Studio样本' },
        false,
        false,
      );
      this.syncRepo.replace(syncState.scope, syncRootId, allCloudFiles, syncAt);
      const grouped = new Map<string, string>();
      for (const file of allCloudFiles) {
        grouped.set(file.groupKey, file.filmId);
      }
      for (const [groupKey, filmId] of grouped) {
        this.syncRepo.choose(syncState.scope, syncRootId, groupKey, filmId, false, null);
      }
    }

    for (const collectionFixture of STUDIO_SAMPLE_COLLECTIONS) {
      const created = this.library.createCollection({
        name: collectionFixture.name,
        description: collectionFixture.description,
      });
      for (const title of collectionFixture.filmTitles) {
        const entry = byTitle.get(title);
        if (entry) {
          this.library.addFilmToCollection(created.id, entry.entryId);
        }
      }
    }
  }

  readImage(relativePath: string): { data: Buffer; mime: string } | null {
    if (relativePath.startsWith('fixture/')) {
      const fileName = basename(relativePath);
      const fullPath = join(this.artworkDir, fileName);
      if (!existsSync(fullPath)) return null;
      return {
        data: readFileSync(fullPath),
        mime: fileName.endsWith('.png') ? 'image/png' : 'image/jpeg',
      };
    }
    return this.images.read(relativePath);
  }

  private assertString(value: unknown, label: string): string {
    if (typeof value !== 'string' || value.length === 0) {
      throw new AppError('VALIDATION', `${label}无效。`);
    }
    return value;
  }

  private appInfo(): AppInfo {
    return {
      appVersion: `${this.appVersion} (AI Studio Preview)`,
      schemaVersion: this.schemaVersion,
      dataDirectory: `[预览临时目录] ${this.profileDir}`,
      backupsDirectory: `[预览临时目录] ${this.backupsDir}`,
      imagesDirectory: `[预览临时目录] ${this.imagesDir}`,
      hasMetadataApiKey: false,
      metadataCredentialState: 'missing',
      settings: this.repo.getSettings(),
      platform: 'studio-browser',
    };
  }

  private settingsState(): SettingsState {
    return {
      settings: this.repo.getSettings(),
      hasMetadataApiKey: false,
      metadataCredentialState: 'missing',
      dataDirectory: `[预览临时目录] ${this.profileDir}`,
      appVersion: `${this.appVersion} (AI Studio Preview)`,
      schemaVersion: this.schemaVersion,
    };
  }

  private idleRefreshStatus(): LibraryRefreshStatus {
    return {
      id: 0,
      busy: false,
      phase: 'idle',
      cancelRequested: false,
      cancelled: false,
      startedAt: null,
      finishedAt: null,
      total: 0,
      completed: 0,
      updated: 0,
      failed: 0,
      skipped: 0,
      imageWarnings: 0,
      imageWarningDetails: [],
      currentTitle: null,
      message: null,
      quark: { state: 'skipped', message: `${STUDIO_DEGRADED_PREFIX}夸克在线刷新仅在桌面应用中可用。` },
      errors: [],
    };
  }

  private updateStatus(error: string | null = null): UpdateStatus {
    return {
      phase: error ? 'error' : 'idle',
      currentVersion: this.appVersion,
      manifest: null,
      downloadedBytes: 0,
      error,
      lastChecked: null,
      preferences: { ...this.updatePrefs },
    };
  }

  private quarkWebStatus(): QuarkWebStatus {
    return {
      state: 'unavailable',
      error: `${STUDIO_DEGRADED_PREFIX}夸克官方网页登录与独立会话仅在 Windows Electron 桌面应用中可用。`,
      loginOpen: false,
    };
  }

  private quarkCliStatus(): QuarkStatus {
    return {
      toolPath: null,
      folder: null,
      recursive: true,
      autoRead: false,
      busy: false,
      error: `${STUDIO_DEGRADED_PREFIX}本地夸克工具桥接仅在桌面应用中可用。`,
      notices: ['浏览器预览环境不会访问本地进程或夸克凭据。'],
      inventory: null,
    };
  }

  private quarkSyncStatus(): QuarkSyncStatus {
    const state = this.syncRepo.state();
    return {
      source: {
        folder: state.folder,
        autoRead: state.autoRead,
        autoImport: state.autoImport,
        matchMode: state.matchMode,
        lastScanAt: state.lastScanAt,
      },
      busy: false,
      phase: 'idle',
      progress: '',
      error: null,
      groups: [],
      videos: 3,
      history: [],
    };
  }

  private degraded(feature: string): never {
    throw new AppError(
      'VALIDATION',
      `${STUDIO_DEGRADED_PREFIX}${feature}仅在 Windows 桌面 Electron 应用中可用，当前浏览器预览已安全降级。`,
    );
  }

  private sampleArtworkChoices(): ArtworkChoice[] {
    return [
      {
        path: 'inception.jpg',
        kind: 'poster',
        scope: 'film',
        label: '预览样本海报 · 盗梦空间',
        url: '/__studio/images/fixture/inception.jpg',
      },
      {
        path: 'interstellar.jpg',
        kind: 'poster',
        scope: 'film',
        label: '预览样本海报 · 星际穿越',
        url: '/__studio/images/fixture/interstellar.jpg',
      },
      {
        path: 'matrix.jpg',
        kind: 'poster',
        scope: 'film',
        label: '预览样本海报 · 黑客帝国',
        url: '/__studio/images/fixture/matrix.jpg',
      },
      {
        path: 'fight.jpg',
        kind: 'poster',
        scope: 'film',
        label: '预览样本海报 · 搏击俱乐部',
        url: '/__studio/images/fixture/fight.jpg',
      },
      {
        path: 'backdrop.jpg',
        kind: 'backdrop',
        scope: 'film',
        label: '预览样本横版背景图',
        url: '/__studio/images/fixture/backdrop.jpg',
      },
      {
        path: 'backdrop.jpg',
        kind: 'still',
        scope: 'film',
        label: '预览样本剧照（不写入磁盘缓存）',
        url: '/__studio/images/fixture/backdrop.jpg',
      },
    ];
  }

  async dispatch(channel: string, args: unknown[] = []): Promise<unknown> {
    if (this.disposed) {
      throw new AppError('INTERNAL', 'Studio 预览服务已关闭。');
    }

    switch (channel) {
      /* App */
      case 'app:info':
        return this.appInfo();
      case 'app:openExternal':
        this.degraded('打开系统外部浏览器');
      case 'app:openFolder':
        this.degraded('打开本地文件夹');
      case 'app:relaunch':
        this.degraded('重启桌面应用');

      /* Library */
      case 'library:home':
        return this.library.getHome();
      case 'library:stats':
        return this.library.getStats();
      case 'library:list':
        return this.library.listEntries((args[0] ?? {}) as LibraryQuery);
      case 'library:years':
        return this.library.listYears();
      case 'library:detail':
        return this.library.getFilmDetail(this.assertString(args[0], '作品 ID'));
      case 'library:createManual': {
        const payload = (args[0] ?? {}) as Record<string, unknown>;
        return this.library.createManualFilm({
          title: this.assertString(payload.title, '标题'),
          originalTitle: (payload.originalTitle as string | null) ?? null,
          year: (payload.year as number | null) ?? null,
          overview: (payload.overview as string | null) ?? null,
          mediaType: (payload.mediaType as MediaType) ?? 'movie',
          entry: (payload.entry ?? {}) as EntryPatch,
        });
      }
      case 'library:updateFilm':
        return this.library.updateFilm(
          this.assertString(args[0], '作品 ID'),
          (args[1] ?? {}) as FilmPatch,
        );
      case 'library:updateEntry':
        return this.library.updateEntry(
          this.assertString(args[0], '收藏 ID'),
          (args[1] ?? {}) as EntryPatch,
        );
      case 'library:removeFilm':
        return this.library.removeFilm(this.assertString(args[0], '作品 ID'));
      case 'library:importCandidate':
        return this.library.importCandidate(
          args[0] as MetadataCandidate,
          (args[1] ?? {}) as EntryPatch,
        );
      case 'library:assignFranchise':
        return this.library.assignFranchise(
          args[0] as string[],
          args[1] === null ? null : this.assertString(args[1], '文件夹名称'),
        );
      case 'library:refreshStatus':
        return this.idleRefreshStatus();
      case 'library:refreshAll':
        return {
          ...this.idleRefreshStatus(),
          id: 1,
          startedAt: new Date().toISOString(),
          finishedAt: new Date().toISOString(),
          message: `${STUDIO_DEGRADED_PREFIX}已跳过线上 TMDB/夸克刷新，当前仅运行本地样本库。`,
        };
      case 'library:cancelRefresh':
        return this.idleRefreshStatus();

      /* Collections */
      case 'collections:list':
        return this.library.listCollections();
      case 'collections:detail':
        return this.library.getCollectionWithEntries(this.assertString(args[0], '专题 ID'));
      case 'collections:create': {
        const payload = (args[0] ?? {}) as Record<string, unknown>;
        return this.library.createCollection({
          name: this.assertString(payload.name, '专题名称'),
          description: (payload.description as string | null) ?? null,
        });
      }
      case 'collections:update': {
        const payload = (args[1] ?? {}) as Record<string, unknown>;
        return this.library.updateCollection(this.assertString(args[0], '专题 ID'), {
          ...(payload.name !== undefined ? { name: String(payload.name) } : {}),
          ...(payload.description !== undefined
            ? { description: payload.description as string | null }
            : {}),
        });
      }
      case 'collections:remove':
        this.library.deleteCollection(this.assertString(args[0], '专题 ID'));
        return;
      case 'collections:addFilm':
        return this.library.addFilmToCollection(
          this.assertString(args[0], '专题 ID'),
          this.assertString(args[1], '收藏 ID'),
        );
      case 'collections:removeFilm':
        return this.library.removeFilmFromCollection(
          this.assertString(args[0], '专题 ID'),
          this.assertString(args[1], '收藏 ID'),
        );
      case 'collections:reorder':
        if (!Array.isArray(args[0])) throw new AppError('VALIDATION', '排序数据无效。');
        return this.library.reorderCollections(args[0].map((id) => String(id)));

      /* Resources */
      case 'resources:list':
        return this.library.listResources(this.assertString(args[0], '作品 ID'));
      case 'resources:create':
        return this.library.createResource((args[0] ?? {}) as ResourceInput);
      case 'resources:update':
        return this.library.updateResource(
          this.assertString(args[0], '资源 ID'),
          (args[1] ?? {}) as Partial<ResourceInput>,
        );
      case 'resources:remove':
        this.library.deleteResource(this.assertString(args[0], '资源 ID'));
        return;
      case 'resources:open':
        this.degraded('调用系统浏览器打开外链');
      case 'resources:copy':
        return;

      /* Metadata */
      case 'metadata:artwork': {
        this.library.getFilmDetail(this.assertString(args[0], '作品 ID'));
        return this.sampleArtworkChoices();
      }
      case 'metadata:selectArtwork': {
        const filmId = this.assertString(args[0], '作品 ID');
        const kind = args[1] === 'backdrop' ? 'backdrop' : 'poster';
        const fileName = args[2] === null ? null : this.assertString(args[2], '图片标识');
        const url = fileName ? `${STUDIO_ARTWORK_ORIGIN}/${basename(fileName)}` : null;
        return this.library.selectArtwork(filmId, kind, url, false, kind === 'backdrop' ? 'season' : undefined);
      }
      case 'metadata:resolveSeries':
        return { updated: 0, failed: 0 };
      case 'metadata:seasons':
      case 'metadata:search':
      case 'metadata:candidate':
      case 'metadata:refresh':
        throw new AppError(
          'NO_API_KEY',
          `${STUDIO_DEGRADED_PREFIX}当前未接入在线 TMDB API Key；可使用「手动添加」完整体验收藏流程。`,
        );
      case 'metadata:verifyKey':
      case 'metadata:saveKey':
      case 'metadata:clearKey':
        this.degraded('TMDB 凭据加密存储（Windows DPAPI）');

      /* Settings */
      case 'settings:get':
        return this.settingsState();
      case 'settings:update':
        this.library.updateSettings((args[0] ?? {}) as Partial<AppSettings>);
        return this.settingsState();

      /* Data / Backup */
      case 'data:createBackup':
        return this.backup.createBackup('studio-preview');
      case 'data:validateBackup':
        return this.backup.validateBackup(this.assertString(args[0], '备份路径'));
      case 'data:chooseBackupFile':
        this.degraded('选择本机备份文件');
      case 'data:restore':
        this.degraded('恢复本地数据库备份');
      case 'data:exportJson':
        return this.backup.exportJson(this.exportsDir);
      case 'data:exportForTv':
        return this.backup.exportForTv(this.exportsDir);

      /* Updates */
      case 'updates:status':
        return this.updateStatus();
      case 'updates:configure': {
        const patch = (args[0] ?? {}) as Partial<UpdatePreferences>;
        if (patch.mirror !== undefined) {
          this.updatePrefs.mirror = validateMirror(patch.mirror);
        }
        if (typeof patch.automatic === 'boolean') this.updatePrefs.automatic = patch.automatic;
        if (typeof patch.preview === 'boolean') this.updatePrefs.preview = patch.preview;
        return this.updateStatus();
      }
      case 'updates:check':
        return this.updateStatus(
          `${STUDIO_DEGRADED_PREFIX}应用内更新检查与签名校验仅在已打包的桌面应用中执行。`,
        );
      case 'updates:download':
      case 'updates:install':
        this.degraded('应用内下载与安装更新');

      /* Quark (strictly degraded in browser preview) */
      case 'quark-web:status':
      case 'quark-web:check':
      case 'quark-web:disconnect':
        return this.quarkWebStatus();
      case 'quark-web:connect':
      case 'quark-web:finishLogin':
      case 'quark-web:list':
        this.degraded('夸克网页登录与云端目录浏览');
      case 'quark:status':
        return this.quarkCliStatus();
      case 'quark:chooseTool':
      case 'quark:browse':
      case 'quark:selectFolder':
      case 'quark:scan':
        this.degraded('夸克官方工具本地目录读取');
      case 'quark:cancel':
        return;
      case 'quark-sync:status':
        return this.quarkSyncStatus();
      case 'quark-sync:configure':
      case 'quark-sync:scan':
      case 'quark-sync:match':
      case 'quark-sync:search':
      case 'quark-sync:confirm':
      case 'quark-sync:createManual':
      case 'quark-sync:confirmHigh':
      case 'quark-sync:linkExisting':
      case 'quark-sync:ignore':
        this.degraded('夸克云端目录同步与自动匹配');
      case 'quark-sync:cancel':
        return;

      default:
        throw new AppError('INTERNAL', `${STUDIO_DEGRADED_PREFIX}不支持的通道：${channel}`);
    }
  }

  async handleRpc(channel: string, args: unknown[] = []) {
    try {
      const data = await this.dispatch(channel, args);
      return { ok: true as const, data };
    } catch (error) {
      return { ok: false as const, error: toSerializedError(error) };
    }
  }

  dispose(): void {
    if (this.disposed) return;
    this.disposed = true;
    try {
      this.db.close();
    } catch {
      // ignore already closed
    }
    rmSync(this.profileDir, { recursive: true, force: true });
  }
}
