import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { LanSyncServer, isPrivateLanAddress } from '../electron/main/services/lanSyncServer';
import { MediaPrecomputeCache, computePrecomputeKey, planStoryboard } from '../electron/main/services/mediaPrecompute';

const tempDirs: string[] = [];
const activeServers: LanSyncServer[] = [];

afterEach(async () => {
  while (activeServers.length > 0) {
    const server = activeServers.pop();
    if (server) await server.stop();
  }
  while (tempDirs.length > 0) {
    const dir = tempDirs.pop();
    if (dir) await fs.rm(dir, { recursive: true, force: true });
  }
});

describe('LanSyncServer', () => {
  it('validates private LAN addresses and rejects public IPs', () => {
    expect(isPrivateLanAddress('127.0.0.1')).toBe(true);
    expect(isPrivateLanAddress('::ffff:192.168.1.42')).toBe(true);
    expect(isPrivateLanAddress('10.0.0.5')).toBe(true);
    expect(isPrivateLanAddress('172.16.4.1')).toBe(true);
    expect(isPrivateLanAddress('8.8.8.8')).toBe(false);
    expect(isPrivateLanAddress('172.32.0.1')).toBe(false);
  });

  it('serves info, enforces PIN + rate limit, and delivers transfer + precompute assets', async () => {
    const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'mycinema-lansync-'));
    tempDirs.push(dir);
    const cache = new MediaPrecomputeCache(path.join(dir, 'precompute'));
    const key = computePrecomputeKey('/videos/sample.mkv', 2048, 123);
    await cache.writeManifest({
      version: 1,
      key,
      filmId: 'tmdb-42',
      fileName: 'sample.mkv',
      durationMs: 1_800_000,
      segments: [{ kind: 'intro', startMs: 10_000, endMs: 90_000, source: 'chapter', confidence: 'high' }],
      storyboard: {
        spriteFile: 'sprite.jpg',
        vttFile: 'storyboard.vtt',
        plan: planStoryboard(1_800_000),
      },
      updatedAt: Date.now(),
    });
    await fs.writeFile(path.join(cache.entryDir(key), 'sprite.jpg'), Buffer.from('jpeg-bytes'));
    await fs.writeFile(path.join(cache.entryDir(key), 'storyboard.vtt'), 'WEBVTT\n\n00:00:00.000 --> 00:00:30.000\nsprite.jpg#xywh=0,0,160,90\n');

    const server = new LanSyncServer({
      buildTransferPayload: () => ({
        format: 'my-cinema-export',
        formatVersion: 2,
        films: [{ id: 'film-1', title: 'Test Film' }],
        collectionEntries: [],
        collections: [],
        collectionFilms: [],
        mediaResources: [],
        quarkTransfer: { version: 1, files: [] },
      }),
      precompute: cache,
      appVersion: '1.3.7-test',
    });
    activeServers.push(server);

    const started = await server.start(0);
    expect(started.running).toBe(true);
    expect(started.port).toBeGreaterThan(0);
    expect(started.pin).toMatch(/^[0-9]{6}$/);

    const base = `http://127.0.0.1:${started.port}`;

    // Info endpoint requires no PIN and leaks no private data.
    const infoRes = await fetch(`${base}/api/sync/info`);
    expect(infoRes.status).toBe(200);
    const info = (await infoRes.json()) as { app: string; requiresPin: boolean };
    expect(info.app).toBe('My Cinema');
    expect(info.requiresPin).toBe(true);

    // Wrong PIN -> 401.
    const unauth = await fetch(`${base}/api/sync/transfer`, {
      headers: { 'X-MyCinema-Pin': '000000' },
    });
    expect(unauth.status).toBe(401);

    // Valid PIN -> 200 with transfer payload & precompute summary.
    const transferRes = await fetch(`${base}/api/sync/transfer`, {
      headers: { 'X-MyCinema-Pin': started.pin },
    });
    expect(transferRes.status).toBe(200);
    const transferJson = (await transferRes.json()) as {
      transfer: { format: string; films: unknown[] };
      precompute: Array<{ key: string; spriteFile: string }>;
    };
    expect(transferJson.transfer.format).toBe('my-cinema-export');
    expect(transferJson.transfer.films).toHaveLength(1);
    expect(transferJson.precompute).toHaveLength(1);
    expect(transferJson.precompute[0].key).toBe(key);

    // Manifest & asset fetch with valid PIN.
    const manifestRes = await fetch(`${base}/api/sync/precompute/${key}/manifest`, {
      headers: { 'X-MyCinema-Pin': started.pin },
    });
    expect(manifestRes.status).toBe(200);

    const spriteRes = await fetch(`${base}/api/sync/precompute/${key}/asset/sprite.jpg`, {
      headers: { 'X-MyCinema-Pin': started.pin },
    });
    expect(spriteRes.status).toBe(200);
    expect(await spriteRes.text()).toBe('jpeg-bytes');

    // Path traversal blocked.
    const escapeRes = await fetch(`${base}/api/sync/precompute/${key}/asset/..%2Fsecret.txt`, {
      headers: { 'X-MyCinema-Pin': started.pin },
    });
    expect(escapeRes.status).toBe(404);

    // Rate limiting after 10 bad attempts -> 429.
    const refreshed = server.refreshPin();
    expect(refreshed.pin).toMatch(/^[0-9]{6}$/);
    const wrongPin = refreshed.pin === '111111' ? '222222' : '111111';
    for (let i = 0; i < 10; i++) {
      const r = await fetch(`${base}/api/sync/transfer`, {
        headers: { 'X-MyCinema-Pin': wrongPin },
      });
      expect(r.status).toBe(401);
    }
    const limited = await fetch(`${base}/api/sync/transfer`, {
      headers: { 'X-MyCinema-Pin': refreshed.pin },
    });
    expect(limited.status).toBe(429);
  });
});
