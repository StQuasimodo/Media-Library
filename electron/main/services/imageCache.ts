import { createHash } from 'node:crypto';
import { copyFileSync, existsSync, mkdirSync, readdirSync, readFileSync, renameSync, rmdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve, sep } from 'node:path';

export type ImageKind = 'poster' | 'backdrop';

const MIME_TO_EXT: Record<string, string> = {
  'image/jpeg': 'jpg',
  'image/jpg': 'jpg',
  'image/png': 'png',
  'image/webp': 'webp',
};

const EXT_TO_MIME: Record<string, string> = {
  jpg: 'image/jpeg',
  png: 'image/png',
  webp: 'image/webp',
};

/** Relative cache paths only: `<kind>/<2 hex>/<40 hex>.<ext>`. */
const MANUAL_PATTERN = /^(poster|backdrop)\/manual\/([A-Za-z0-9_-]{1,180}\.(?:jpg|png|webp))\.(jpg|png|webp)$/;
const RELATIVE_PATTERN = /^(?:(poster|backdrop)\/(?:[0-9a-f]{2}\/[0-9a-f]{40}\.(?:jpg|png|webp)|manual\/[A-Za-z0-9_-]{1,180}\.(?:jpg|png|webp)\.(?:jpg|png|webp))|backdrop\/(?:season\/[0-9]+-[0-9]+|series\/[0-9]+)\/[a-f0-9]{40}\.(?:jpg|png|webp))$/;

export class ImageCacheError extends Error {
  constructor(message: string, readonly reason: 'network' | 'status' | 'type' | 'size' | 'write') {
    super(message);
    this.name = 'ImageCacheError';
  }
}

export interface ImageCacheOptions {
  root: string;
  fetchImpl?: typeof fetch;
  timeoutMs?: number;
  maxBytes?: number;
}

export interface PruneImagesResult {
  removed: number;
  reclaimedBytes: number;
}

/**
 * Stores poster/backdrop images outside the database.
 *
 * The database only keeps the relative path, so a wiped cache never affects the
 * collection itself: the app simply re-downloads on demand.
 */
export class ImageCache {
  private readonly root: string;
  private readonly fetchImpl: typeof fetch;
  private readonly timeoutMs: number;
  private readonly maxBytes: number;
  private readonly inFlight = new Map<string, Promise<string>>();
  private tempSeq = 0;

  constructor(options: ImageCacheOptions) {
    this.root = resolve(options.root);
    this.fetchImpl = options.fetchImpl ?? fetch;
    this.timeoutMs = options.timeoutMs ?? 20_000;
    this.maxBytes = options.maxBytes ?? 12 * 1024 * 1024;
  }

  get cacheRoot(): string {
    return this.root;
  }

  /** Downloads `url` (if not cached) and returns the relative cache path. */
  manualUrl(path: string | null | undefined): string | null {
    const match = path ? MANUAL_PATTERN.exec(path) : null;
    return match ? `https://image.tmdb.org/t/p/${match[1] === 'poster' ? 'w780' : 'w1280'}/${match[2]}` : null;
  }

  async store(url: string, kind: ImageKind, manual = false): Promise<string> {
    const source = new URL(url);
    const filename = source.pathname.split('/').at(-1)!;
    if (manual && (source.origin !== 'https://image.tmdb.org' || !/^[A-Za-z0-9_-]{1,180}\.(jpg|png|webp)$/.test(filename) || source.search || source.hash)) throw new ImageCacheError('选图地址无效。', 'type');
    const hash = createHash('sha1').update(url).digest('hex');
    const existing = manual ? Object.keys(EXT_TO_MIME).map(ext => `${kind}/manual/${filename}.${ext}`).find(path => this.resolveRelative(path)) : this.findExisting(kind, hash);
    if (existing) return existing;

    const flightKey = manual ? `${kind}:manual:${filename}` : `${kind}:${hash}`;
    const active = this.inFlight.get(flightKey);
    if (active) return active;

    const task = this.downloadAndWrite(url, kind, manual, filename, hash).finally(() => {
      if (this.inFlight.get(flightKey) === task) this.inFlight.delete(flightKey);
    });
    this.inFlight.set(flightKey, task);
    return task;
  }

  private async downloadAndWrite(url: string, kind: ImageKind, manual: boolean, filename: string, hash: string): Promise<string> {
    let response: Response;
    try {
      response = await this.fetchImpl(url, {
        signal: AbortSignal.timeout(this.timeoutMs),
        headers: { Accept: 'image/*' },
      });
    } catch (error) {
      throw new ImageCacheError(
        `图片下载失败：${error instanceof Error ? error.message : String(error)}`,
        'network',
      );
    }

    if (!response.ok) {
      response.body?.cancel().catch(() => {});
      throw new ImageCacheError(`图片下载失败：HTTP ${response.status}`, 'status');
    }

    const contentType = (response.headers.get('content-type') ?? '').split(';')[0].trim().toLowerCase();
    const ext = MIME_TO_EXT[contentType];
    if (!ext) {
      response.body?.cancel().catch(() => {});
      throw new ImageCacheError(`图片格式不受支持：${contentType || '未知'}`, 'type');
    }

    const declaredLength = Number(response.headers.get('content-length'));
    if (Number.isFinite(declaredLength) && declaredLength > this.maxBytes) {
      response.body?.cancel().catch(() => {});
      throw new ImageCacheError('图片体积过大。', 'size');
    }

    let buffer: Buffer;
    if (response.body && typeof response.body.getReader === 'function') {
      const reader = response.body.getReader();
      const chunks: Uint8Array[] = [];
      let total = 0;
      try {
        while (true) {
          const { done, value } = await reader.read();
          if (done) break;
          if (!value || value.byteLength === 0) continue;
          total += value.byteLength;
          if (total > this.maxBytes) {
            reader.cancel().catch(() => {});
            throw new ImageCacheError('图片体积过大。', 'size');
          }
          chunks.push(value);
        }
      } catch (error) {
        if (error instanceof ImageCacheError) throw error;
        throw new ImageCacheError(
          `图片读取失败：${error instanceof Error ? error.message : String(error)}`,
          'network',
        );
      }
      buffer = Buffer.concat(chunks, total);
    } else {
      try {
        const arrayBuffer = await response.arrayBuffer();
        buffer = Buffer.from(arrayBuffer);
      } catch (error) {
        throw new ImageCacheError(
          `图片读取失败：${error instanceof Error ? error.message : String(error)}`,
          'network',
        );
      }
    }

    if (buffer.byteLength === 0) throw new ImageCacheError('图片内容为空。', 'type');
    if (buffer.byteLength > this.maxBytes) throw new ImageCacheError('图片体积过大。', 'size');

    const relative = manual ? `${kind}/manual/${filename}.${ext}` : `${kind}/${hash.slice(0, 2)}/${hash}.${ext}`;
    const absolute = join(this.root, relative);
    mkdirSync(dirname(absolute), { recursive: true });
    const temporary = `${absolute}.${process.pid}.${Date.now()}.${++this.tempSeq}.tmp`;
    try {
      writeFileSync(temporary, buffer);
      renameSync(temporary, absolute);
    } catch (error) {
      rmSync(temporary, { force: true });
      throw new ImageCacheError(
        `图片写入失败：${error instanceof Error ? error.message : String(error)}`,
        'write',
      );
    }
    return relative;
  }

  async storeSeason(url:string,externalId:string,scope:'season'|'series'='season'):Promise<string>{
    const identity=/^(\d+):season:(\d+)$/.exec(externalId);if(!identity)throw new ImageCacheError('季标识无效。','type');
    const cached=await this.store(url,'backdrop'),file=cached.split('/').at(-1)!;
    const relative=`backdrop/${scope==='series'?`series/${identity[1]}`:`season/${identity[1]}-${identity[2]}`}/${file}`;
    if (this.resolveRelative(relative)) return relative;
    const absolute=join(this.root,relative);
    mkdirSync(dirname(absolute),{recursive:true});
    const temporary=`${absolute}.${process.pid}.${Date.now()}.${++this.tempSeq}.tmp`;
    try {
      copyFileSync(this.resolveRelative(cached)!,temporary);
      renameSync(temporary,absolute);
    } catch (error) {
      rmSync(temporary,{force:true});
      throw new ImageCacheError(`图片写入失败：${error instanceof Error ? error.message : String(error)}`,'write');
    }
    return relative;
  }

  /** Removes cached image files under `poster/` and `backdrop/` that are no longer referenced. */
  pruneUnused(referencedPaths: Iterable<string>): PruneImagesResult {
    const keep = new Set<string>();
    for (const raw of referencedPaths) {
      if (!raw) continue;
      const normalized = raw.replace(/\\/g, '/').replace(/^\/+/, '');
      if (RELATIVE_PATTERN.test(normalized)) keep.add(normalized);
    }
    let removed = 0;
    let reclaimedBytes = 0;
    const walk = (dir: string, relPrefix: string, isRootKind: boolean) => {
      if (!existsSync(dir)) return;
      let entries;
      try {
        entries = readdirSync(dir, { withFileTypes: true });
      } catch {
        return;
      }
      for (const entry of entries) {
        if (entry.isSymbolicLink()) continue;
        const fullPath = join(dir, entry.name);
        const relPath = `${relPrefix}/${entry.name}`;
        if (entry.isDirectory()) {
          walk(fullPath, relPath, false);
        } else if (entry.isFile() && RELATIVE_PATTERN.test(relPath) && !keep.has(relPath)) {
          try {
            reclaimedBytes += statSync(fullPath).size;
          } catch {
            // Ignore stat races before unlink.
          }
          try {
            rmSync(fullPath, { force: true });
            removed += 1;
          } catch {
            // Ignore locked or already removed files.
          }
        }
      }
      if (!isRootKind) {
        try {
          if (readdirSync(dir).length === 0) rmdirSync(dir);
        } catch {
          // Ignore non-empty or concurrent directory changes.
        }
      }
    };
    for (const kind of ['poster', 'backdrop'] as const) {
      walk(join(this.root, kind), kind, true);
    }
    return { removed, reclaimedBytes };
  }

  /** Absolute path for a stored image, or null when the path is invalid or missing. */
  resolveRelative(relative: string | null | undefined): string | null {
    if (!relative) return null;
    if (!RELATIVE_PATTERN.test(relative)) return null;
    const absolute = resolve(this.root, relative);
    if (!absolute.startsWith(this.root + sep)) return null;
    if (!existsSync(absolute)) return null;
    try {
      if (!statSync(absolute).isFile()) return null;
    } catch {
      return null;
    }
    return absolute;
  }

  read(relative: string | null | undefined): { data: Buffer; mime: string } | null {
    const absolute = this.resolveRelative(relative);
    if (!absolute) return null;
    const ext = absolute.split('.').pop() ?? '';
    const mime = EXT_TO_MIME[ext];
    if (!mime) return null;
    try {
      return { data: readFileSync(absolute), mime };
    } catch {
      return null;
    }
  }

  /** Reads a cached image, or re-downloads a manually selected TMDB artwork when cache is missing. */
  async readOrFetchManual(relative: string | null | undefined): Promise<{ data: Buffer; mime: string } | null> {
    const existing = this.read(relative);
    if (existing) return existing;
    const url = this.manualUrl(relative);
    if (!url || !relative) return null;
    const kind: ImageKind = relative.startsWith('poster/') ? 'poster' : 'backdrop';
    try {
      const stored = await this.store(url, kind, true);
      return this.read(stored);
    } catch {
      return null;
    }
  }

  private findExisting(kind: ImageKind, hash: string): string | null {
    for (const ext of Object.keys(EXT_TO_MIME)) {
      const relative = `${kind}/${hash.slice(0, 2)}/${hash}.${ext}`;
      if (this.resolveRelative(relative)) return relative;
    }
    return null;
  }
}

export { RELATIVE_PATTERN as IMAGE_RELATIVE_PATTERN };
