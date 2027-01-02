import crypto from 'node:crypto';
import fs from 'node:fs/promises';
import path from 'node:path';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';

const execFileAsync = promisify(execFile);

export type SegmentKind = 'recap' | 'intro' | 'credits';

export interface MediaChapter {
  startMs: number;
  endMs?: number;
  title: string;
}

export interface TrustedSegment {
  kind: SegmentKind;
  startMs: number;
  endMs: number;
  source: 'chapter' | 'silence';
  confidence: 'high' | 'medium';
}

export interface SilenceInterval {
  startSec: number;
  endSec: number;
  durationSec: number;
}

export interface StoryboardCue {
  index: number;
  startSec: number;
  endSec: number;
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface StoryboardPlan {
  durationSec: number;
  intervalSec: number;
  columns: number;
  rows: number;
  thumbWidth: number;
  thumbHeight: number;
  frameCount: number;
  cues: StoryboardCue[];
}

export interface PrecomputeManifest {
  version: 1;
  key: string;
  filmId?: string;
  title?: string;
  fileName?: string;
  durationMs: number;
  segments: TrustedSegment[];
  storyboard?: {
    spriteFile: string;
    vttFile: string;
    plan: StoryboardPlan;
  };
  updatedAt: number;
}

const MIN_SEGMENT_MS = 10_000;
const MAX_RECAP_MS = 5 * 60_000;
const MAX_INTRO_MS = 5 * 60_000;
const MAX_CREDITS_MS = 10 * 60_000;

const RECAP_RE =
  /(?:^|[\s\-_:：·•|[(【（])(?:recap|previously(?:\s+on)?|前情(?:提要|回顾)?|上集回顾)(?:$|[\s\-_:：·•|\])】）])/i;
const INTRO_RE =
  /(?:^|[\s\-_:：·•|[(【（])(?:opening(?:\s+(?:theme|credits|sequence|title))?|intro(?:duction)?|op\d*|title\s+sequence|main\s+titles?|片头(?:曲)?|主题曲)(?:$|[\s\-_:：·•|\])】）])/i;
const CREDITS_RE =
  /(?:^|[\s\-_:：·•|[(【（])(?:ending(?:\s+(?:theme|credits|sequence))?|end\s+credits?|credits|outro|ed\d*|片尾(?:曲)?|演职员表?)(?:$|[\s\-_:：·•|\])】）])/i;

export function classifyChapterTitle(title: string): SegmentKind | null {
  const clean = title.trim();
  if (!clean) return null;
  if (RECAP_RE.test(clean)) return 'recap';
  if (INTRO_RE.test(clean)) return 'intro';
  if (CREDITS_RE.test(clean)) return 'credits';
  return null;
}

function withinSegmentWindow(kind: SegmentKind, startMs: number, endMs: number, durationMs: number): boolean {
  const length = endMs - startMs;
  if (length < MIN_SEGMENT_MS) return false;
  if (kind === 'recap') {
    return startMs <= durationMs * 0.25 && length <= MAX_RECAP_MS && endMs <= durationMs * 0.45;
  }
  if (kind === 'intro') {
    return startMs <= durationMs * 0.35 && length <= MAX_INTRO_MS && endMs <= durationMs * 0.5;
  }
  return startMs >= durationMs * 0.65 && length <= MAX_CREDITS_MS;
}

export function extractTrustedSegmentsFromChapters(
  chapters: readonly MediaChapter[],
  durationMs: number,
): TrustedSegment[] {
  if (!chapters.length || durationMs <= MIN_SEGMENT_MS) return [];
  const sorted = [...chapters].sort((a, b) => a.startMs - b.startMs);
  const found: TrustedSegment[] = [];
  const seenKinds = new Set<SegmentKind>();

  for (let i = 0; i < sorted.length; i += 1) {
    const chapter = sorted[i];
    const kind = classifyChapterTitle(chapter.title);
    if (!kind || seenKinds.has(kind)) continue;
    const startMs = Math.max(0, Math.round(chapter.startMs));
    const rawEnd =
      chapter.endMs != null && chapter.endMs > startMs
        ? chapter.endMs
        : i + 1 < sorted.length
          ? sorted[i + 1].startMs
          : durationMs;
    const endMs = Math.min(durationMs, Math.round(rawEnd));
    if (!withinSegmentWindow(kind, startMs, endMs, durationMs)) continue;
    const overlaps = found.some((other) => startMs < other.endMs && other.startMs < endMs);
    if (overlaps) continue;
    seenKinds.add(kind);
    found.push({ kind, startMs, endMs, source: 'chapter', confidence: 'high' });
  }
  return found;
}

export function parseSilenceIntervals(ffmpegStderr: string): SilenceInterval[] {
  const intervals: SilenceInterval[] = [];
  let pendingStart: number | null = null;
  const startRe = /silence_start:\s*([0-9]+(?:\.[0-9]+)?)/;
  const endRe = /silence_end:\s*([0-9]+(?:\.[0-9]+)?)(?:\s*\|\s*silence_duration:\s*([0-9]+(?:\.[0-9]+)?))?/;

  for (const line of ffmpegStderr.split(/\r?\n/)) {
    const startMatch = startRe.exec(line);
    if (startMatch) {
      pendingStart = Number.parseFloat(startMatch[1]);
      continue;
    }
    const endMatch = endRe.exec(line);
    if (endMatch) {
      const endSec = Number.parseFloat(endMatch[1]);
      const durationSec = endMatch[2]
        ? Number.parseFloat(endMatch[2])
        : pendingStart != null
          ? Math.max(0, endSec - pendingStart)
          : 0;
      const startSec = pendingStart != null ? pendingStart : Math.max(0, endSec - durationSec);
      intervals.push({ startSec, endSec, durationSec });
      pendingStart = null;
    }
  }
  return intervals;
}

/**
 * Detects a plausible TV opening sequence framed by silence boundaries
 * (45s..180s long, starting within the first 25% of an episode).
 */
export function detectIntroFromSilences(
  silences: readonly SilenceInterval[],
  durationMs: number,
): TrustedSegment | null {
  if (silences.length < 2 || durationMs < 10 * 60_000) return null;
  const maxStartSec = (durationMs / 1000) * 0.25;
  let best: { startMs: number; endMs: number; score: number } | null = null;

  for (let i = 0; i < silences.length - 1; i += 1) {
    const lead = silences[i];
    if (lead.endSec > maxStartSec) break;
    for (let j = i + 1; j < silences.length; j += 1) {
      const tail = silences[j];
      const spanSec = tail.startSec - lead.endSec;
      if (spanSec < 45) continue;
      if (spanSec > 180) break;
      // Favor classic 85-95s TV openings and stronger silence boundaries.
      const proximityTo90s = 1 - Math.min(1, Math.abs(spanSec - 90) / 90);
      const silenceStrength = Math.min(1, (lead.durationSec + tail.durationSec) / 2.5);
      const score = proximityTo90s * 0.65 + silenceStrength * 0.35;
      if (!best || score > best.score) {
        best = {
          startMs: Math.round(lead.endSec * 1000),
          endMs: Math.round(tail.startSec * 1000),
          score,
        };
      }
    }
  }

  if (!best) return null;
  return {
    kind: 'intro',
    startMs: best.startMs,
    endMs: best.endMs,
    source: 'silence',
    confidence: 'medium',
  };
}

export function planStoryboard(
  durationMs: number,
  options: { maxFrames?: number; thumbWidth?: number; thumbHeight?: number; columns?: number } = {},
): StoryboardPlan {
  const durationSec = Math.max(1, Math.floor(durationMs / 1000));
  const maxFrames = Math.max(1, Math.min(120, options.maxFrames ?? 100));
  const thumbWidth = options.thumbWidth ?? 160;
  const thumbHeight = options.thumbHeight ?? 90;
  const columns = Math.max(1, options.columns ?? 10);

  const intervalSec = Math.max(5, Math.ceil(durationSec / maxFrames));
  const frameCount = Math.max(1, Math.min(maxFrames, Math.ceil(durationSec / intervalSec)));
  const rows = Math.ceil(frameCount / columns);
  const cues: StoryboardCue[] = [];

  for (let index = 0; index < frameCount; index += 1) {
    const startSec = index * intervalSec;
    const endSec = Math.min(durationSec, (index + 1) * intervalSec);
    const col = index % columns;
    const row = Math.floor(index / columns);
    cues.push({
      index,
      startSec,
      endSec,
      x: col * thumbWidth,
      y: row * thumbHeight,
      width: thumbWidth,
      height: thumbHeight,
    });
  }

  return {
    durationSec,
    intervalSec,
    columns,
    rows,
    thumbWidth,
    thumbHeight,
    frameCount,
    cues,
  };
}

function formatVttTime(totalSec: number): string {
  const clamped = Math.max(0, Math.floor(totalSec));
  const hours = Math.floor(clamped / 3600);
  const minutes = Math.floor((clamped % 3600) / 60);
  const seconds = clamped % 60;
  return `${String(hours).padStart(2, '0')}:${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}.000`;
}

export function formatStoryboardVtt(plan: StoryboardPlan, spriteFileName: string): string {
  const lines = ['WEBVTT', ''];
  for (const cue of plan.cues) {
    lines.push(`${formatVttTime(cue.startSec)} --> ${formatVttTime(cue.endSec)}`);
    lines.push(`${spriteFileName}#xywh=${cue.x},${cue.y},${cue.width},${cue.height}`);
    lines.push('');
  }
  return lines.join('\n');
}

export function computePrecomputeKey(filePath: string, sizeBytes: number, mtimeMs: number): string {
  return crypto
    .createHash('sha256')
    .update(`${path.resolve(filePath)}|${sizeBytes}|${Math.trunc(mtimeMs)}`)
    .digest('hex')
    .slice(0, 32);
}

/**
 * Bounded disk cache for desktop-precomputed storyboard sprites and segment manifests.
 * Enforces a strict byte quota with oldest-first (LRU mtime) eviction.
 */
export class MediaPrecomputeCache {
  readonly rootDir: string;
  readonly maxBytes: number;

  constructor(rootDir: string, maxBytes = 64 * 1024 * 1024) {
    this.rootDir = rootDir;
    this.maxBytes = Math.max(1024 * 1024, maxBytes);
  }

  entryDir(key: string): string {
    if (!/^[a-f0-9]{16,64}$/.test(key)) {
      throw new Error(`Invalid precompute cache key: ${key}`);
    }
    return path.join(this.rootDir, key);
  }

  async readManifest(key: string): Promise<PrecomputeManifest | null> {
    const manifestPath = path.join(this.entryDir(key), 'manifest.json');
    try {
      const raw = await fs.readFile(manifestPath, 'utf8');
      const parsed = JSON.parse(raw) as PrecomputeManifest;
      if (parsed.version !== 1 || parsed.key !== key) return null;
      const now = new Date();
      await fs.utimes(this.entryDir(key), now, now).catch(() => undefined);
      return parsed;
    } catch {
      return null;
    }
  }

  async writeManifest(manifest: PrecomputeManifest): Promise<string> {
    const dir = this.entryDir(manifest.key);
    await fs.mkdir(dir, { recursive: true });
    const target = path.join(dir, 'manifest.json');
    const tmp = `${target}.tmp`;
    await fs.writeFile(tmp, JSON.stringify(manifest, null, 2), 'utf8');
    await fs.rename(tmp, target);
    await this.enforceQuota();
    return target;
  }

  async enforceQuota(): Promise<{ totalBytes: number; evicted: number }> {
    await fs.mkdir(this.rootDir, { recursive: true });
    const entries = await fs.readdir(this.rootDir, { withFileTypes: true });
    const sized: Array<{ dir: string; bytes: number; mtimeMs: number }> = [];
    let totalBytes = 0;

    for (const entry of entries) {
      if (!entry.isDirectory()) continue;
      const dir = path.join(this.rootDir, entry.name);
      const stat = await fs.stat(dir).catch(() => null);
      if (!stat) continue;
      const bytes = await this.dirSize(dir);
      totalBytes += bytes;
      sized.push({ dir, bytes, mtimeMs: stat.mtimeMs });
    }

    sized.sort((a, b) => a.mtimeMs - b.mtimeMs);
    let evicted = 0;
    for (const item of sized) {
      if (totalBytes <= this.maxBytes) break;
      await fs.rm(item.dir, { recursive: true, force: true });
      totalBytes -= item.bytes;
      evicted += 1;
    }
    return { totalBytes, evicted };
  }

  async listManifests(): Promise<PrecomputeManifest[]> {
    await fs.mkdir(this.rootDir, { recursive: true });
    const entries = await fs.readdir(this.rootDir, { withFileTypes: true }).catch(() => []);
    const result: PrecomputeManifest[] = [];
    for (const entry of entries) {
      if (!entry.isDirectory() || !/^[a-f0-9]{16,64}$/.test(entry.name)) continue;
      const manifest = await this.readManifest(entry.name);
      if (manifest) result.push(manifest);
    }
    result.sort((a, b) => b.updatedAt - a.updatedAt);
    return result;
  }

  async stats(): Promise<{ entries: number; totalBytes: number; maxBytes: number }> {
    await fs.mkdir(this.rootDir, { recursive: true });
    const entries = await fs.readdir(this.rootDir, { withFileTypes: true }).catch(() => []);
    let count = 0;
    let totalBytes = 0;
    for (const entry of entries) {
      if (!entry.isDirectory() || !/^[a-f0-9]{16,64}$/.test(entry.name)) continue;
      count += 1;
      totalBytes += await this.dirSize(path.join(this.rootDir, entry.name));
    }
    return { entries: count, totalBytes, maxBytes: this.maxBytes };
  }

  async readEntryFile(key: string, fileName: string): Promise<Buffer | null> {
    if (!/^[A-Za-z0-9._-]{1,64}$/.test(fileName) || fileName.includes('..')) return null;
    try {
      const target = path.join(this.entryDir(key), fileName);
      return await fs.readFile(target);
    } catch {
      return null;
    }
  }

  async clear(): Promise<{ removed: number; reclaimedBytes: number }> {
    const before = await this.stats();
    await fs.rm(this.rootDir, { recursive: true, force: true });
    await fs.mkdir(this.rootDir, { recursive: true });
    return { removed: before.entries, reclaimedBytes: before.totalBytes };
  }

  private async dirSize(dir: string): Promise<number> {
    const files = await fs.readdir(dir, { withFileTypes: true }).catch(() => []);
    let bytes = 0;
    for (const file of files) {
      const full = path.join(dir, file.name);
      if (file.isFile()) {
        const stat = await fs.stat(full).catch(() => null);
        if (stat) bytes += stat.size;
      }
    }
    return bytes;
  }
}

export async function probeMediaChapters(
  filePath: string,
  ffprobeBin = 'ffprobe',
): Promise<{ available: boolean; durationMs: number; chapters: MediaChapter[] }> {
  try {
    const { stdout } = await execFileAsync(
      ffprobeBin,
      ['-v', 'quiet', '-print_format', 'json', '-show_format', '-show_chapters', filePath],
      { timeout: 15_000, maxBuffer: 4 * 1024 * 1024 },
    );
    const parsed = JSON.parse(stdout) as {
      format?: { duration?: string };
      chapters?: Array<{ start_time?: string; end_time?: string; tags?: { title?: string } }>;
    };
    const durationSec = Number.parseFloat(parsed.format?.duration ?? '0');
    const durationMs = Number.isFinite(durationSec) && durationSec > 0 ? Math.round(durationSec * 1000) : 0;
    const chapters: MediaChapter[] = (parsed.chapters ?? [])
      .map((ch) => ({
        startMs: Math.round(Number.parseFloat(ch.start_time ?? '0') * 1000),
        endMs: ch.end_time ? Math.round(Number.parseFloat(ch.end_time) * 1000) : undefined,
        title: ch.tags?.title ?? '',
      }))
      .filter((ch) => Number.isFinite(ch.startMs) && ch.startMs >= 0);
    return { available: true, durationMs, chapters };
  } catch {
    return { available: false, durationMs: 0, chapters: [] };
  }
}

export async function generateStoryboardSprite(
  filePath: string,
  plan: StoryboardPlan,
  targetSpritePath: string,
  ffmpegBin = 'ffmpeg',
): Promise<boolean> {
  try {
    const vf = `fps=1/${plan.intervalSec},scale=${plan.thumbWidth}:${plan.thumbHeight}:force_original_aspect_ratio=decrease,pad=${plan.thumbWidth}:${plan.thumbHeight}:(ow-iw)/2:(oh-ih)/2:black,tile=${plan.columns}x${plan.rows}`;
    const tmp = `${targetSpritePath}.tmp.jpg`;
    await execFileAsync(
      ffmpegBin,
      ['-y', '-v', 'error', '-i', filePath, '-frames:v', '1', '-vf', vf, '-q:v', '6', tmp],
      { timeout: 90_000, maxBuffer: 2 * 1024 * 1024 },
    );
    await fs.rename(tmp, targetSpritePath);
    return true;
  } catch {
    await fs.rm(`${targetSpritePath}.tmp.jpg`, { force: true }).catch(() => undefined);
    return false;
  }
}

export interface PrecomputeResult {
  available: boolean;
  cached: boolean;
  reason?: string;
  manifest?: PrecomputeManifest;
}

export interface PrecomputeOptions {
  filmId?: string;
  title?: string;
  ffprobeBin?: string;
  ffmpegBin?: string;
  generateSprite?: boolean;
}

export async function precomputeLocalMedia(
  filePath: string,
  cache: MediaPrecomputeCache,
  ffprobeOrOptions: string | PrecomputeOptions = 'ffprobe',
): Promise<PrecomputeResult> {
  const opts: PrecomputeOptions =
    typeof ffprobeOrOptions === 'string' ? { ffprobeBin: ffprobeOrOptions } : ffprobeOrOptions;
  const stat = await fs.stat(filePath).catch(() => null);
  if (!stat || !stat.isFile()) {
    return { available: false, cached: false, reason: '本地视频文件不存在或无法读取。' };
  }
  const key = computePrecomputeKey(filePath, stat.size, stat.mtimeMs);
  const existing = await cache.readManifest(key);
  if (existing) {
    return { available: true, cached: true, manifest: existing };
  }
  const probed = await probeMediaChapters(filePath, opts.ffprobeBin ?? 'ffprobe');
  if (!probed.available) {
    return { available: false, cached: false, reason: '未检测到 ffprobe，跳过本地预计算。' };
  }
  const segments = extractTrustedSegmentsFromChapters(probed.chapters, probed.durationMs);
  const plan = probed.durationMs > 0 ? planStoryboard(probed.durationMs) : undefined;
  const dir = cache.entryDir(key);
  await fs.mkdir(dir, { recursive: true });
  let storyboard: PrecomputeManifest['storyboard'];
  if (plan) {
    const vttFile = 'storyboard.vtt';
    const spriteFile = 'sprite.jpg';
    await fs.writeFile(path.join(dir, vttFile), formatStoryboardVtt(plan, spriteFile), 'utf8');
    if (opts.generateSprite !== false) {
      await generateStoryboardSprite(filePath, plan, path.join(dir, spriteFile), opts.ffmpegBin ?? 'ffmpeg');
    }
    storyboard = { spriteFile, vttFile, plan };
  }
  const manifest: PrecomputeManifest = {
    version: 1,
    key,
    filmId: opts.filmId,
    title: opts.title,
    fileName: path.basename(filePath),
    durationMs: probed.durationMs,
    segments,
    storyboard,
    updatedAt: Date.now(),
  };
  await cache.writeManifest(manifest);
  return { available: true, cached: false, manifest };
}

export interface PrecomputeJob {
  filePath: string;
  filmId?: string;
  title?: string;
}

export interface PrecomputeQueueStatus {
  running: boolean;
  pending: number;
  currentTitle: string | null;
  completed: number;
  failed: number;
  lastMessage: string | null;
}

/** Lightweight serial background queue so precomputation never saturates desktop I/O or CPU. */
export class PrecomputeQueue {
  private readonly pending: PrecomputeJob[] = [];
  private readonly seen = new Set<string>();
  private running = false;
  private currentTitle: string | null = null;
  private completed = 0;
  private failed = 0;
  private lastMessage: string | null = null;
  private readonly worker: (job: PrecomputeJob) => Promise<PrecomputeResult>;

  constructor(
    cache: MediaPrecomputeCache,
    worker?: (job: PrecomputeJob) => Promise<PrecomputeResult>,
  ) {
    this.worker =
      worker ??
      ((job) => precomputeLocalMedia(job.filePath, cache, { filmId: job.filmId, title: job.title, generateSprite: true }));
  }

  enqueue(job: PrecomputeJob): PrecomputeQueueStatus {
    const normalized = path.resolve(job.filePath);
    if (!this.seen.has(normalized)) {
      this.seen.add(normalized);
      this.pending.push({ ...job, filePath: normalized });
      if (!this.running) void this.drain();
    }
    return this.status();
  }

  status(): PrecomputeQueueStatus {
    return {
      running: this.running,
      pending: this.pending.length,
      currentTitle: this.currentTitle,
      completed: this.completed,
      failed: this.failed,
      lastMessage: this.lastMessage,
    };
  }

  clearQueue(): void {
    this.pending.length = 0;
    this.seen.clear();
  }

  private async drain(): Promise<void> {
    if (this.running) return;
    this.running = true;
    try {
      while (this.pending.length > 0) {
        const job = this.pending.shift()!;
        this.currentTitle = job.title || path.basename(job.filePath);
        try {
          const result = await this.worker(job);
          if (result.available) {
            this.completed += 1;
            this.lastMessage = result.cached
              ? `已命中缓存：${this.currentTitle}`
              : `已完成预计算：${this.currentTitle}`;
          } else {
            this.failed += 1;
            this.lastMessage = result.reason ?? `无法预计算：${this.currentTitle}`;
          }
        } catch (error) {
          this.failed += 1;
          this.lastMessage = error instanceof Error ? error.message : String(error);
        } finally {
          this.seen.delete(job.filePath);
        }
      }
    } finally {
      this.running = false;
      this.currentTitle = null;
    }
  }
}
