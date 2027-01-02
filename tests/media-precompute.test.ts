import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import {
  MediaPrecomputeCache,
  PrecomputeQueue,
  classifyChapterTitle,
  computePrecomputeKey,
  detectIntroFromSilences,
  extractTrustedSegmentsFromChapters,
  formatStoryboardVtt,
  parseSilenceIntervals,
  planStoryboard,
  precomputeLocalMedia,
} from '../electron/main/services/mediaPrecompute';

const tempDirs: string[] = [];

afterEach(async () => {
  while (tempDirs.length > 0) {
    const dir = tempDirs.pop();
    if (dir) await fs.rm(dir, { recursive: true, force: true });
  }
});

describe('mediaPrecompute', () => {
  it('extracts trusted recap, intro, and credits segments while rejecting generic titles', () => {
    const durationMs = 2_400_000;
    const segments = extractTrustedSegmentsFromChapters(
      [
        { startMs: 0, title: '前情提要' },
        { startMs: 45_000, title: 'Opening Theme' },
        { startMs: 135_000, title: '第一幕' },
        { startMs: 1_200_000, title: 'Chapter 2' },
        { startMs: 2_220_000, title: 'End Credits' },
      ],
      durationMs,
    );
    expect(segments).toHaveLength(3);
    expect(segments[0]).toMatchObject({ kind: 'recap', startMs: 0, endMs: 45_000, source: 'chapter' });
    expect(segments[1]).toMatchObject({ kind: 'intro', startMs: 45_000, endMs: 135_000, source: 'chapter' });
    expect(segments[2]).toMatchObject({ kind: 'credits', startMs: 2_220_000, endMs: 2_400_000, source: 'chapter' });
    expect(classifyChapterTitle('第一幕')).toBeNull();
  });

  it('detects TV intro candidate from ffmpeg silencedetect output', () => {
    const stderr = [
      '[silencedetect @ 0x1] silence_start: 118.2',
      '[silencedetect @ 0x1] silence_end: 120.0 | silence_duration: 1.8',
      '[silencedetect @ 0x1] silence_start: 210.0',
      '[silencedetect @ 0x1] silence_end: 211.5 | silence_duration: 1.5',
      '[silencedetect @ 0x1] silence_start: 900.0',
      '[silencedetect @ 0x1] silence_end: 901.0 | silence_duration: 1.0',
    ].join('\n');
    const silences = parseSilenceIntervals(stderr);
    expect(silences).toHaveLength(3);
    const intro = detectIntroFromSilences(silences, 2_700_000);
    expect(intro).toMatchObject({
      kind: 'intro',
      startMs: 120_000,
      endMs: 210_000,
      source: 'silence',
      confidence: 'medium',
    });
  });

  it('plans bounded storyboard grids and formats valid WebVTT cues', () => {
    const plan = planStoryboard(3_600_000, { maxFrames: 60, columns: 10, thumbWidth: 160, thumbHeight: 90 });
    expect(plan.intervalSec).toBe(60);
    expect(plan.frameCount).toBe(60);
    expect(plan.rows).toBe(6);
    expect(plan.cues[0]).toMatchObject({ x: 0, y: 0, width: 160, height: 90 });
    expect(plan.cues[11]).toMatchObject({ x: 160, y: 90 });

    const vtt = formatStoryboardVtt(plan, 'sprite.jpg');
    expect(vtt).toContain('WEBVTT');
    expect(vtt).toContain('00:00:00.000 --> 00:01:00.000');
    expect(vtt).toContain('sprite.jpg#xywh=0,0,160,90');
  });

  it('enforces bounded LRU byte quota in MediaPrecomputeCache', async () => {
    const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'mycinema-precompute-'));
    tempDirs.push(dir);
    const cache = new MediaPrecomputeCache(dir, 1024 * 1024); // 1 MiB quota

    const keyOld = computePrecomputeKey('/videos/ep01.mkv', 1000, 1);
    const keyNew = computePrecomputeKey('/videos/ep02.mkv', 1000, 2);

    await cache.writeManifest({
      version: 1,
      key: keyOld,
      durationMs: 600_000,
      segments: [],
      updatedAt: 1,
    });
    // Add a 700 KiB dummy sprite to old entry and backdate its mtime.
    const oldDir = cache.entryDir(keyOld);
    await fs.writeFile(path.join(oldDir, 'sprite.jpg'), Buffer.alloc(700 * 1024));
    const oldTime = new Date(Date.now() - 60_000);
    await fs.utimes(oldDir, oldTime, oldTime);

    await cache.writeManifest({
      version: 1,
      key: keyNew,
      durationMs: 600_000,
      segments: [],
      updatedAt: 2,
    });
    await fs.writeFile(path.join(cache.entryDir(keyNew), 'sprite.jpg'), Buffer.alloc(700 * 1024));

    const { evicted } = await cache.enforceQuota();
    expect(evicted).toBe(1);
    expect(await cache.readManifest(keyOld)).toBeNull();
    expect(await cache.readManifest(keyNew)).not.toBeNull();
  });

  it('precomputeLocalMedia degrades gracefully for missing files and returns cached manifests immediately', async () => {
    const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'mycinema-precompute-e2e-'));
    tempDirs.push(dir);
    const cache = new MediaPrecomputeCache(path.join(dir, 'cache'));

    const missing = await precomputeLocalMedia(path.join(dir, 'does-not-exist.mkv'), cache);
    expect(missing.available).toBe(false);
    expect(missing.cached).toBe(false);

    const videoFile = path.join(dir, 'sample.mkv');
    await fs.writeFile(videoFile, Buffer.from('dummy-video'));
    const stat = await fs.stat(videoFile);
    const key = computePrecomputeKey(videoFile, stat.size, stat.mtimeMs);
    await cache.writeManifest({
      version: 1,
      key,
      durationMs: 1_200_000,
      segments: [{ kind: 'intro', startMs: 0, endMs: 90_000, source: 'chapter', confidence: 'high' }],
      updatedAt: Date.now(),
    });

    const hit = await precomputeLocalMedia(videoFile, cache, 'nonexistent-ffprobe-binary');
    expect(hit.available).toBe(true);
    expect(hit.cached).toBe(true);
    expect(hit.manifest?.segments).toHaveLength(1);
  });

  it('lists manifests, reads bounded entry files safely, reports stats, and clears cache', async () => {
    const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'mycinema-precompute-stats-'));
    tempDirs.push(dir);
    const cache = new MediaPrecomputeCache(dir, 16 * 1024 * 1024);
    const key = computePrecomputeKey('/videos/movie.mkv', 4096, 100);
    await cache.writeManifest({
      version: 1,
      key,
      filmId: 'tmdb-123',
      fileName: 'movie.mkv',
      durationMs: 5_400_000,
      segments: [],
      updatedAt: 500,
    });
    await fs.writeFile(path.join(cache.entryDir(key), 'sprite.jpg'), Buffer.from('fake-jpeg'));

    const manifests = await cache.listManifests();
    expect(manifests).toHaveLength(1);
    expect(manifests[0].filmId).toBe('tmdb-123');

    const spriteBytes = await cache.readEntryFile(key, 'sprite.jpg');
    expect(spriteBytes?.toString()).toBe('fake-jpeg');
    expect(await cache.readEntryFile(key, '../secret.txt')).toBeNull();
    expect(await cache.readEntryFile('../escape', 'manifest.json')).toBeNull();

    const stats = await cache.stats();
    expect(stats.entries).toBe(1);
    expect(stats.totalBytes).toBeGreaterThan(0);

    await cache.clear();
    const afterClear = await cache.stats();
    expect(afterClear.entries).toBe(0);
    expect(afterClear.totalBytes).toBe(0);
  });

  it('PrecomputeQueue deduplicates files and processes cached entries serially', async () => {
    const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'mycinema-precompute-queue-'));
    tempDirs.push(dir);
    const cache = new MediaPrecomputeCache(path.join(dir, 'cache'));
    const videoFile = path.join(dir, 'episode.mkv');
    await fs.writeFile(videoFile, Buffer.from('dummy-video'));
    const stat = await fs.stat(videoFile);
    const key = computePrecomputeKey(videoFile, stat.size, stat.mtimeMs);
    await cache.writeManifest({
      version: 1,
      key,
      durationMs: 1_800_000,
      segments: [],
      updatedAt: Date.now(),
    });

    const queue = new PrecomputeQueue(cache, (job) =>
      precomputeLocalMedia(job.filePath, cache, {
        ffprobeBin: 'nonexistent-ffprobe',
        ffmpegBin: 'nonexistent-ffmpeg',
        filmId: job.filmId,
        title: job.title,
      }),
    );
    const first = queue.enqueue({ filePath: videoFile, filmId: 'film-1', title: 'Test' });
    expect(first.running).toBe(true);
    const dup = queue.enqueue({ filePath: videoFile, filmId: 'film-1', title: 'Test' });
    expect(dup.pending).toBe(0);

    // Wait briefly for the serial worker to finish the cached lookup.
    await new Promise((resolve) => setTimeout(resolve, 100));
    const status = queue.status();
    expect(status.running).toBe(false);
    expect(status.pending).toBe(0);
    expect(status.completed).toBe(1);
  });
});
