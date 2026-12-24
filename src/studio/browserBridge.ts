import type { ApiEnvelope, CinemaApi } from '../shared/api';
import { validateHttpUrl } from '../shared/validation';

export interface StudioBridgeOptions {
  rpcUrl?: string;
  imageBase?: string;
  fetchImpl?: typeof fetch;
  clipboardWrite?: (text: string) => Promise<void>;
}

/**
 * Browser-only CinemaApi adapter used exclusively in `preview:studio` mode.
 * Never imported by Electron main/preload or production renderer bundles.
 */
export function createStudioCinemaApi(options: StudioBridgeOptions = {}): CinemaApi {
  const rpcUrl = options.rpcUrl ?? '/__studio/rpc';
  const fetchImpl = options.fetchImpl ?? globalThis.fetch.bind(globalThis);

  const invoke = async <T>(channel: string, ...args: unknown[]): Promise<T> => {
    const response = await fetchImpl(rpcUrl, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ channel, args }),
    });
    const payload = (await response.json()) as ApiEnvelope<T>;
    if (!payload.ok) {
      const error = new Error(payload.error.message);
      error.name = payload.error.code;
      throw error;
    }
    return payload.data;
  };

  const copyText = async (text: string): Promise<void> => {
    if (typeof text !== 'string') {
      const error = new Error('复制内容无效。');
      error.name = 'VALIDATION';
      throw error;
    }
    if (options.clipboardWrite) {
      await options.clipboardWrite(text);
      return;
    }
    if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
      try {
        await navigator.clipboard.writeText(text);
        return;
      } catch {
        // Headless/iframe preview may restrict Clipboard API; fall through cleanly.
      }
    }
    await invoke<void>('resources:copy', text);
  };

  const openExternalGuarded = async (url: string): Promise<void> => {
    const validated = validateHttpUrl(url);
    if (!validated.ok) {
      const error = new Error(validated.message);
      error.name = 'VALIDATION';
      throw error;
    }
    const error = new Error(
      `[AI Studio 浏览器预览模式] 为遵守安全隔离策略，预览环境不会自动拉起外部页面：${validated.value.toString()}`,
    );
    error.name = 'VALIDATION';
    throw error;
  };

  return {
    updates: {
      status: () => invoke('updates:status'),
      configure: (patch) => invoke('updates:configure', patch),
      check: () => invoke('updates:check'),
      download: () => invoke('updates:download'),
      install: () => invoke('updates:install'),
    },
    quarkSync: {
      status: () => invoke('quark-sync:status'),
      configure: (folderId, autoRead, autoImport, mode) =>
        invoke('quark-sync:configure', folderId, autoRead, autoImport, mode),
      scan: () => invoke('quark-sync:scan'),
      match: () => invoke('quark-sync:match'),
      search: (key, query) => invoke('quark-sync:search', key, query),
      confirm: (key, externalId, mediaType) => invoke('quark-sync:confirm', key, externalId, mediaType),
      confirmBatch: (items) => invoke('quark-sync:confirmBatch', items),
      createManual: (key, query) => invoke('quark-sync:createManual', key, query),
      confirmHigh: () => invoke('quark-sync:confirmHigh'),
      linkExisting: (key, filmId) => invoke('quark-sync:linkExisting', key, filmId),
      ignore: (key, ignored) => invoke('quark-sync:ignore', key, ignored),
      undo: (id) => invoke('quark-sync:undo', id),
      rematch: (key) => invoke('quark-sync:rematch', key),
      cancel: () => invoke('quark-sync:cancel'),
    },
    quarkWeb: {
      status: () => invoke('quark-web:status'),
      connect: () => invoke('quark-web:connect'),
      finishLogin: () => invoke('quark-web:finishLogin'),
      check: () => invoke('quark-web:check'),
      list: (id) => invoke('quark-web:list', id),
      disconnect: () => invoke('quark-web:disconnect'),
    },
    quark: {
      status: () => invoke('quark:status'),
      chooseTool: () => invoke('quark:chooseTool'),
      browse: (folderId) => invoke('quark:browse', folderId),
      selectFolder: (folderId, recursive, autoRead) =>
        invoke('quark:selectFolder', folderId, recursive, autoRead),
      scan: () => invoke('quark:scan'),
      cancel: () => invoke('quark:cancel'),
    },
    app: {
      info: () => invoke('app:info'),
      openExternal: openExternalGuarded,
      openFolder: (kind) => invoke('app:openFolder', kind),
      relaunch: () => invoke('app:relaunch'),
    },
    library: {
      assignFranchise: (filmIds, title) => invoke('library:assignFranchise', filmIds, title),
      refreshAll: () => invoke('library:refreshAll'),
      refreshStatus: () => invoke('library:refreshStatus'),
      cancelRefresh: () => invoke('library:cancelRefresh'),
      home: () => invoke('library:home'),
      stats: () => invoke('library:stats'),
      list: (query) => invoke('library:list', query),
      years: () => invoke('library:years'),
      detail: (filmId) => invoke('library:detail', filmId),
      createManual: (input) => invoke('library:createManual', input),
      updateFilm: (filmId, patch) => invoke('library:updateFilm', filmId, patch),
      updateEntry: (entryId, patch) => invoke('library:updateEntry', entryId, patch),
      removeFilm: (filmId) => invoke('library:removeFilm', filmId),
      importCandidate: (candidate, entry) => invoke('library:importCandidate', candidate, entry),
    },
    collections: {
      list: () => invoke('collections:list'),
      detail: (collectionId) => invoke('collections:detail', collectionId),
      create: (input) => invoke('collections:create', input),
      update: (id, patch) => invoke('collections:update', id, patch),
      remove: (id) => invoke('collections:remove', id),
      addFilm: (collectionId, entryId) => invoke('collections:addFilm', collectionId, entryId),
      removeFilm: (collectionId, entryId) => invoke('collections:removeFilm', collectionId, entryId),
      reorder: (ids) => invoke('collections:reorder', ids),
    },
    resources: {
      list: (filmId) => invoke('resources:list', filmId),
      create: (input) => invoke('resources:create', input),
      update: (id, patch) => invoke('resources:update', id, patch),
      remove: (id) => invoke('resources:remove', id),
      open: openExternalGuarded,
      copy: copyText,
    },
    metadata: {
      artwork: (filmId) => invoke('metadata:artwork', filmId),
      selectArtwork: (filmId, kind, path) => invoke('metadata:selectArtwork', filmId, kind, path),
      resolveSeries: () => invoke('metadata:resolveSeries'),
      seasons: (seriesId) => invoke('metadata:seasons', seriesId),
      search: (options) => invoke('metadata:search', options),
      candidate: (externalId, mediaType) => invoke('metadata:candidate', externalId, mediaType),
      refresh: (filmId) => invoke('metadata:refresh', filmId),
      verifyKey: (key) => invoke('metadata:verifyKey', key),
      saveKey: (key) => invoke('metadata:saveKey', key),
      clearKey: () => invoke('metadata:clearKey'),
    },
    settings: {
      get: () => invoke('settings:get'),
      update: (patch) => invoke('settings:update', patch),
    },
    data: {
      createBackup: () => invoke('data:createBackup'),
      validateBackup: (path) => invoke('data:validateBackup', path),
      chooseBackupFile: () => invoke('data:chooseBackupFile'),
      restore: (path) => invoke('data:restore', path),
      exportJson: () => invoke('data:exportJson'),
      exportForTv: () => invoke('data:exportForTv'),
    },
  };
}

export function installStudioBridge(options: StudioBridgeOptions = {}): CinemaApi {
  const target = globalThis as unknown as {
    __MYCINEMA_IMAGE_BASE__?: string;
    __MYCINEMA_STUDIO_PREVIEW__?: boolean;
    cinema?: CinemaApi;
  };
  target.__MYCINEMA_IMAGE_BASE__ = options.imageBase ?? '/__studio/images/';
  target.__MYCINEMA_STUDIO_PREVIEW__ = true;
  if (!target.cinema) {
    target.cinema = createStudioCinemaApi(options);
  }
  return target.cinema;
}
