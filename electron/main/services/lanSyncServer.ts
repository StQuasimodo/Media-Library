import { randomInt, timingSafeEqual } from 'node:crypto';
import http, { type IncomingMessage, type ServerResponse } from 'node:http';
import os from 'node:os';
import type { MediaPrecomputeCache, PrecomputeManifest } from './mediaPrecompute';

export interface LanSyncStatus {
  running: boolean;
  port: number;
  pin: string;
  addresses: string[];
  lastSyncAt: string | null;
}

export interface LanSyncServerOptions {
  buildTransferPayload: () => unknown;
  precompute: MediaPrecomputeCache;
  appVersion: string;
  preferredPort?: number;
}

const DEFAULT_PORT = 37890;
const MAX_FAILURES_PER_IP = 10;
const FAILURE_WINDOW_MS = 5 * 60_000;
const MAX_TRANSFER_BYTES = 8 * 1024 * 1024;

export function isPrivateLanAddress(rawAddress: string | undefined): boolean {
  if (!rawAddress) return false;
  let addr = rawAddress.trim().toLowerCase();
  if (addr.startsWith('::ffff:')) addr = addr.slice(7);
  if (addr === '::1' || addr === '127.0.0.1') return true;
  if (addr.startsWith('fe80:') || addr.startsWith('fc') || addr.startsWith('fd')) return true;
  const parts = addr.split('.').map((part) => Number(part));
  if (parts.length !== 4 || parts.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) return false;
  const [a, b] = parts;
  if (a === 10 || a === 127) return true;
  if (a === 192 && b === 168) return true;
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 169 && b === 254) return true;
  return false;
}

export function listLocalLanIpv4Addresses(): string[] {
  const interfaces = os.networkInterfaces();
  const result: string[] = [];
  for (const entries of Object.values(interfaces)) {
    if (!entries) continue;
    for (const entry of entries) {
      if (entry.family !== 'IPv4' || entry.internal) continue;
      if (isPrivateLanAddress(entry.address) && !result.includes(entry.address)) {
        result.push(entry.address);
      }
    }
  }
  return result;
}

function generatePin(): string {
  return String(randomInt(100_000, 1_000_000));
}

function pinsEqual(provided: string, expected: string): boolean {
  const a = Buffer.from(provided, 'utf8');
  const b = Buffer.from(expected, 'utf8');
  if (a.length !== b.length) return false;
  return timingSafeEqual(a, b);
}

/**
 * Lightweight read-only LAN HTTP server for pushing desktop library transfers
 * and precomputed storyboard/segment caches to Android TV.
 */
export class LanSyncServer {
  private server: http.Server | null = null;
  private port = 0;
  private pin = generatePin();
  private lastSyncAt: string | null = null;
  private readonly failures = new Map<string, { count: number; resetAt: number }>();

  constructor(private readonly options: LanSyncServerOptions) {}

  status(): LanSyncStatus {
    const running = this.server !== null && this.port > 0;
    const addresses = running
      ? listLocalLanIpv4Addresses().map((ip) => `${ip}:${this.port}`)
      : [];
    return {
      running,
      port: running ? this.port : 0,
      pin: this.pin,
      addresses,
      lastSyncAt: this.lastSyncAt,
    };
  }

  refreshPin(): LanSyncStatus {
    this.pin = generatePin();
    this.failures.clear();
    return this.status();
  }

  async start(portOverride?: number): Promise<LanSyncStatus> {
    if (this.server) return this.status();
    const targetPort = portOverride ?? this.options.preferredPort ?? DEFAULT_PORT;
    this.pin = generatePin();
    this.failures.clear();

    const server = http.createServer((req, res) => {
      void this.handleRequest(req, res);
    });
    server.requestTimeout = 15_000;
    server.headersTimeout = 10_000;

    try {
      await this.listen(server, targetPort);
    } catch (error) {
      // If preferred default port is busy, fall back to an ephemeral port.
      if (portOverride === undefined && targetPort !== 0) {
        await this.listen(server, 0);
      } else {
        throw error;
      }
    }

    const address = server.address();
    this.port = typeof address === 'object' && address ? address.port : 0;
    this.server = server;
    return this.status();
  }

  async stop(): Promise<LanSyncStatus> {
    const current = this.server;
    this.server = null;
    this.port = 0;
    this.failures.clear();
    if (current) {
      await new Promise<void>((resolve) => {
        current.close(() => resolve());
      });
    }
    return this.status();
  }

  private listen(server: http.Server, port: number): Promise<void> {
    return new Promise((resolve, reject) => {
      const onError = (err: Error) => {
        server.off('listening', onListening);
        reject(err);
      };
      const onListening = () => {
        server.off('error', onError);
        resolve();
      };
      server.once('error', onError);
      server.once('listening', onListening);
      server.listen(port, '0.0.0.0');
    });
  }

  private isRateLimited(ip: string): boolean {
    const entry = this.failures.get(ip);
    if (!entry) return false;
    if (Date.now() > entry.resetAt) {
      this.failures.delete(ip);
      return false;
    }
    return entry.count >= MAX_FAILURES_PER_IP;
  }

  private recordFailure(ip: string): void {
    const now = Date.now();
    const existing = this.failures.get(ip);
    if (!existing || now > existing.resetAt) {
      this.failures.set(ip, { count: 1, resetAt: now + FAILURE_WINDOW_MS });
    } else {
      existing.count += 1;
    }
  }

  private sendJson(res: ServerResponse, statusCode: number, body: unknown): void {
    const data = Buffer.from(JSON.stringify(body), 'utf8');
    res.writeHead(statusCode, {
      'Content-Type': 'application/json; charset=utf-8',
      'Content-Length': String(data.length),
      'Cache-Control': 'no-store',
    });
    res.end(data);
  }

  private async handleRequest(req: IncomingMessage, res: ServerResponse): Promise<void> {
    const remoteIp = req.socket.remoteAddress ?? '';
    if (!isPrivateLanAddress(remoteIp)) {
      this.sendJson(res, 403, { error: 'LAN access only' });
      return;
    }
    if (req.method !== 'GET') {
      this.sendJson(res, 405, { error: 'Method not allowed' });
      return;
    }

    const url = new URL(req.url ?? '/', 'http://localhost');
    const pathname = url.pathname;

    if (pathname === '/api/sync/info') {
      this.sendJson(res, 200, {
        app: 'My Cinema',
        version: this.options.appVersion,
        protocolVersion: 1,
        requiresPin: true,
      });
      return;
    }

    if (this.isRateLimited(remoteIp)) {
      this.sendJson(res, 429, { error: 'Too many invalid PIN attempts' });
      return;
    }

    const providedPin = String(req.headers['x-mycinema-pin'] ?? '').trim();
    if (!providedPin || !pinsEqual(providedPin, this.pin)) {
      this.recordFailure(remoteIp);
      this.sendJson(res, 401, { error: 'Invalid PIN' });
      return;
    }

    try {
      if (pathname === '/api/sync/transfer') {
        const transfer = this.options.buildTransferPayload();
        const manifests = await this.options.precompute.listManifests();
        const precomputeSummary = manifests.slice(0, 64).map((m: PrecomputeManifest) => ({
          key: m.key,
          filmId: m.filmId ?? '',
          fileName: m.fileName ?? '',
          updatedAt: m.updatedAt,
          hasSprite: Boolean(m.storyboard?.spriteFile),
          spriteFile: m.storyboard?.spriteFile ?? null,
          vttFile: m.storyboard?.vttFile ?? null,
        }));
        const body = Buffer.from(
          JSON.stringify({
            protocolVersion: 1,
            transfer,
            precompute: precomputeSummary,
          }),
          'utf8',
        );
        if (body.length > MAX_TRANSFER_BYTES) {
          this.sendJson(res, 413, { error: 'Transfer payload exceeds 8 MiB TV limit' });
          return;
        }
        this.lastSyncAt = new Date().toISOString();
        res.writeHead(200, {
          'Content-Type': 'application/json; charset=utf-8',
          'Content-Length': String(body.length),
          'Cache-Control': 'no-store',
        });
        res.end(body);
        return;
      }

      const manifestMatch = pathname.match(/^\/api\/sync\/precompute\/([a-f0-9]{16,64})\/manifest$/);
      if (manifestMatch) {
        const manifest = await this.options.precompute.readManifest(manifestMatch[1]);
        if (!manifest) {
          this.sendJson(res, 404, { error: 'Manifest not found' });
          return;
        }
        this.sendJson(res, 200, manifest);
        return;
      }

      const assetMatch = pathname.match(/^\/api\/sync\/precompute\/([a-f0-9]{16,64})\/asset\/([A-Za-z0-9._-]{1,64})$/);
      if (assetMatch) {
        const bytes = await this.options.precompute.readEntryFile(assetMatch[1], assetMatch[2]);
        if (!bytes) {
          this.sendJson(res, 404, { error: 'Asset not found' });
          return;
        }
        const contentType = assetMatch[2].endsWith('.jpg')
          ? 'image/jpeg'
          : assetMatch[2].endsWith('.vtt')
            ? 'text/vtt; charset=utf-8'
            : 'application/octet-stream';
        res.writeHead(200, {
          'Content-Type': contentType,
          'Content-Length': String(bytes.length),
          'Cache-Control': 'no-store',
        });
        res.end(bytes);
        return;
      }

      this.sendJson(res, 404, { error: 'Not found' });
    } catch (error) {
      this.sendJson(res, 500, { error: error instanceof Error ? error.message : 'Sync failed' });
    }
  }
}
