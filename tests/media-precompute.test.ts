import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import {
  MediaPrecomputeCache,
  classifyChapterTitle,
  computePrecomputeKey,
  detectIntroFromSilences,
  extractTrustedSegmentsFromChapters,
  formatStoryboardVtt,
  parseSilenceIntervals,
  planStoryboard,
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
});
