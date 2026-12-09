#!/usr/bin/env node
/**
 * AI Studio browser preview server (`pnpm preview:studio` / `npm run preview:studio`).
 *
 * Serves both:
 *   - Desktop preview (`/?mode=desktop` / `--desktop`): the real untouched React renderer
 *     (`src/renderer`) bridged to an isolated temporary SQLite/LibraryService instance.
 *   - Android TV preview (`/?mode=tv` / `--tv` / `/tv`): an isolated 16:9 remote-first
 *     browser mirror of `android-tv/` backed by the exact same temporary SQLite service.
 *
 * Production Electron builds, `src/renderer/`, `android-tv/`, and `vite.config.ts` remain untouched.
 */
import { build as esbuildBuild } from 'esbuild';
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { createServer } from 'vite';

const root = process.cwd();
const host = process.env.HOST || '0.0.0.0';
const port = Number.parseInt(process.env.PORT || '3000', 10) || 3000;
const emptyMode = process.argv.includes('--empty') || process.env.MY_CINEMA_STUDIO_EMPTY === '1';
const defaultMode =
  process.argv.includes('--desktop') || process.env.MY_CINEMA_STUDIO_MODE === 'desktop'
    ? 'desktop'
    : 'tv';

const TV_INDEX_HTML = `<!doctype html>
<html lang="zh-CN">
  <head>
    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <title>My Cinema TV · AI Studio 预览</title>
    <meta name="description" content="My Cinema Android TV 浏览器交互预览（AI Studio 云端开发环境）" />
  </head>
  <body>
    <div id="tv-root"></div>
    <script type="module" src="/src/studio/tv/tvEntry.tsx"></script>
  </body>
</html>
`;

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let bytes = 0;
    req.on('data', (chunk) => {
      bytes += chunk.length;
      if (bytes > 2 * 1024 * 1024) {
        reject(new Error('RPC payload too large'));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}'));
      } catch (error) {
        reject(error);
      }
    });
    req.on('error', reject);
  });
}

async function loadPreviewServiceModule() {
  const outDir = join(root, '.harness');
  mkdirSync(outDir, { recursive: true });
  const outfile = join(outDir, 'studio-preview-service.mjs');
  await esbuildBuild({
    entryPoints: [join(root, 'src', 'studio', 'previewService.ts')],
    outfile,
    bundle: true,
    platform: 'node',
    format: 'esm',
    target: 'node22',
    external: ['better-sqlite3'],
    logLevel: 'warning',
    banner: {
      js: "import { createRequire as __cr } from 'node:module'; const require = __cr(import.meta.url);",
    },
  });
  return import(`${pathToFileURL(outfile).href}?t=${Date.now()}`);
}

async function buildBrowserBridgeScript() {
  const result = await esbuildBuild({
    entryPoints: [join(root, 'src', 'studio', 'bridgeEntry.ts')],
    bundle: true,
    write: false,
    platform: 'browser',
    format: 'iife',
    target: 'chrome120',
    logLevel: 'warning',
  });
  return result.outputFiles[0].text;
}

const [{ StudioPreviewService }, bridgeScript] = await Promise.all([
  loadPreviewServiceModule(),
  buildBrowserBridgeScript(),
]);

const service = await StudioPreviewService.create({ repoRoot: root, empty: emptyMode });

function resolvePreviewMode(pathname, searchParams) {
  if (pathname === '/tv' || pathname === '/tv.html') return 'tv';
  if (pathname === '/desktop' || pathname === '/desktop.html') return 'desktop';
  const param = searchParams.get('mode');
  if (param === 'tv' || param === 'desktop') return param;
  return defaultMode;
}

const studioPreviewPlugin = {
  name: 'my-cinema-studio-preview',
  configureServer(server) {
    server.middlewares.use(async (req, res, next) => {
      const url = new URL(req.url ?? '/', `http://127.0.0.1:${port}`);
      const pathname = decodeURIComponent(url.pathname);

      if (req.method === 'GET' && pathname === '/__studio/bridge.js') {
        res.writeHead(200, {
          'content-type': 'text/javascript; charset=utf-8',
          'cache-control': 'no-store',
        });
        res.end(bridgeScript);
        return;
      }

      if (req.method === 'POST' && pathname === '/__studio/rpc') {
        try {
          const body = await readJsonBody(req);
          const payload = await service.handleRpc(String(body.channel ?? ''), Array.isArray(body.args) ? body.args : []);
          res.writeHead(200, {
            'content-type': 'application/json; charset=utf-8',
            'cache-control': 'no-store',
          });
          res.end(JSON.stringify(payload));
        } catch (error) {
          res.writeHead(400, {
            'content-type': 'application/json; charset=utf-8',
            'cache-control': 'no-store',
          });
          res.end(
            JSON.stringify({
              ok: false,
              error: {
                code: 'VALIDATION',
                message: error instanceof Error ? error.message : String(error),
              },
            }),
          );
        }
        return;
      }

      if (req.method === 'GET' && pathname.startsWith('/__studio/images/')) {
        const relative = pathname.slice('/__studio/images/'.length);
        const file = service.readImage(relative);
        if (!file) {
          res.writeHead(404, { 'content-type': 'text/plain; charset=utf-8' });
          res.end('not found');
          return;
        }
        res.writeHead(200, {
          'content-type': file.mime,
          'cache-control': 'public, max-age=300',
        });
        res.end(file.data);
        return;
      }

      if (
        req.method === 'GET' &&
        (pathname === '/' || pathname === '/index.html' || pathname === '/tv' || pathname === '/tv.html')
      ) {
        const mode = resolvePreviewMode(pathname, url.searchParams);
        if (mode === 'tv') {
          try {
            const html = await server.transformIndexHtml(req.url ?? '/', TV_INDEX_HTML);
            res.writeHead(200, {
              'content-type': 'text/html; charset=utf-8',
              'cache-control': 'no-store',
            });
            res.end(html);
          } catch (error) {
            next(error);
          }
          return;
        }
      }

      next();
    });
  },
  transformIndexHtml(html) {
    if (html.includes('id="tv-root"')) {
      return html;
    }
    return html.replace(
      '</head>',
      '    <script src="/__studio/bridge.js"></script>\n  </head>',
    );
  },
};

const viteServer = await createServer({
  root,
  configFile: join(root, 'vite.config.ts'),
  mode: 'development',
  base: '/',
  plugins: [studioPreviewPlugin],
  server: {
    host,
    port,
    strictPort: true,
    allowedHosts: true,
    hmr: process.env.DISABLE_HMR === 'true' ? false : undefined,
  },
});

await viteServer.listen();
console.log(
  `[preview:studio] My Cinema AI Studio 浏览器预览已启动（默认：${defaultMode === 'tv' ? '电视端 TV' : '桌面端 Desktop'}，${emptyMode ? '空库模式' : '样本数据模式'}，临时数据目录：${service.profileDir}）`,
);
viteServer.printUrls();

let stopping = false;
async function shutdown(code = 0) {
  if (stopping) return;
  stopping = true;
  try {
    await viteServer.close();
  } catch {
    // ignore
  }
  service.dispose();
  process.exit(code);
}

process.on('SIGINT', () => void shutdown(0));
process.on('SIGTERM', () => void shutdown(0));
