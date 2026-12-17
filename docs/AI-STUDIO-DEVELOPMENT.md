# AI Studio 云端浏览器预览开发说明

[返回文档目录](README.md) · [开发与打包](DEVELOPMENT.md) · [架构说明](ARCHITECTURE.md)

## 1. 设计目标与隔离边界

My Cinema 的正式形态仍然是 **Windows Electron 45（SQLite 本地优先）** 与 **Android TV 原生 Java** 应用。
AI Studio 浏览器预览模式仅用于在云端无桌面显示环境（Linux Headless 容器）中实时启动、浏览和调试现有 `src/renderer` 真实 React 界面，**不会**将项目迁移为纯 Web 应用，也不改动任何 Electron 安全边界或 Android TV 代码。

### 严格隔离原则

- **零生产侵入**：`src/renderer/`、`electron/main/`、`electron/preload/`、`vite.config.ts` 与 `android-tv/` 均不引入任何 Studio 预览代码或样本数据。
- **独立目录**：浏览器预览适配层全部收敛在 `src/studio/` 与 `scripts/studio-preview.mjs`：
  - `src/studio/fixtures.ts`：确定性合成样本数据，复用 `tests/fixtures/frontend-artwork/` 合法测试素材，不含任何真实 TMDB Key、夸克 Cookie、个人收藏或真实网盘分享链接。
  - `src/studio/previewService.ts`：Node 侧预览服务，直接复用真实 `openLibraryDatabase`（`better-sqlite3`）、`LibraryRepository`、`LibraryService`、`ImageCache`、`SyncRepository` 与 `BackupService`，运行在系统临时目录（退出时自动清理）。
  - `src/studio/browserBridge.ts` / `src/studio/bridgeEntry.ts`：浏览器侧 `CinemaApi` 适配器，仅由 `scripts/studio-preview.mjs` 在运行时注入 `window.cinema` 和 `window.__MYCINEMA_IMAGE_BASE__ = '/__studio/images/'`。
- **云端环境识别清单（`metadata.json` 与 `index.html`）**：根目录保留的 `metadata.json` 以及 `index.html` 中的描述/OpenGraph 元标签仅用于 AI Studio 云端容器识别与预览展示，不改变 Windows Electron 桌面端的正式运行与打包形态。
- **生产 CSP 与构建不变**：`vite.config.ts` 保持正式 Electron CSP（`default-src 'self'`、`connect-src 'self'`、`img-src 'self' data: mycinema: https://image.tmdb.org`）、`base: './'` 与端口 `5273`；`tsconfig.json` 保持覆盖 `src`、`electron`、`tests`、`vite.config.ts` 与 `scripts/desktop-smoke.ts`；`pnpm build` / `npm run build` 产出的 `dist/` 与 `dist-electron/` 不包含任何 Studio 预览脚本。

---

## 2. 启动方式

### 显式启动 AI Studio 浏览器预览（任意平台）

```bash
pnpm preview:studio           # 默认进入电视端（Android TV）浏览器预览，页面底部可一键切回桌面端
pnpm preview:studio:tv        # 显式以电视端（Android TV）预览启动
pnpm preview:studio:desktop   # 显式以桌面端（Windows React 生产界面）预览启动
```

- 默认监听 `0.0.0.0:3000`（可通过环境变量 `HOST` / `PORT` 覆盖）。
- 浏览器地址支持 `/?mode=tv`（或 `/tv`）与 `/?mode=desktop`（或 `/desktop`）切换，两种预览共享同一份隔离临时 SQLite 数据库与图片缓存。
- 电视端浏览器预览代码完全收敛在 `src/studio/tv/`，忠实还原 `android-tv/`（`MainActivity.java`、`RemoteUi.java`、`MediaBrowserActivity.java`、`PlayerActivity.java` HUD）的深色令牌、导航滑块、海报墙、系列文件夹、详情滚动虚化、想看队列、专题、设置与键盘方向键/虚拟遥控器交互；**不会**修改任何 `android-tv/` 原生源码。
- 传入 `--empty` 或设置 `MY_CINEMA_STUDIO_EMPTY=1` 可启动空收藏库预览，用于检验空状态排版。

### 正式桌面开发与容器自动回退

- **Windows / macOS / 有桌面环境的 Linux**：`pnpm dev`（`scripts/dev.mjs`）保持原有语义不变——在 `5273` 端口启动 Vite 并拉起真实 Electron 主进程与 preload 热重启。
- **无桌面显示环境的 Linux 云端容器（如 AI Studio 预览面板）**：当 `scripts/dev.mjs` 检测到 `linux` 且不存在 `DISPLAY`、`WAYLAND_DISPLAY` 与 `MY_CINEMA_DEV_ELECTRON_BINARY` 时，自动转入 `scripts/studio-preview.mjs`（端口 `3000`），避免 Electron 进程启动崩溃导致预览中断。

---

## 3. 样本数据覆盖范围

`src/studio/fixtures.ts` 通过真实 `LibraryService`、`ImageCache` 与 `SyncRepository` 写入隔离临时 SQLite 数据库，覆盖以下界面场景：

| 场景 | 样本条目 | 验证重点 |
|---|---|---|
| 普通电影 + 宽幅背景 | 《盗梦空间》《星际穿越》《搏击俱乐部》 | 首页主视觉、海报墙、详情滚动画幅、多种观看状态（已看完/想看/暂不观看） |
| 系列电影 | 《黑客帝国》《黑客帝国2：重装上阵》 | `tmdb:collection:2344` 同系列聚合、系列文件夹视图与排序 |
| 分季剧集 | 《暗黑 · 第1季》《暗黑 · 第2季》 | `<seriesId>:season:<N>` 身份、季级背景缓存路径（`backdrop/season/...`） |
| 缺失海报与背景 | 《没有剧照的电影》 | 首页轨道、海报墙、想看与详情页无图渐变与文字降级 |
| 多规格资源 | 手动分享条目 + `QuarkCloudResource` | 4K/Remux/HDR10/Dolby Atmos/1080p/内封中字/可用/未检查/不可用状态与规格标签 |
| 专题编排 | 梦境与时间 / 赛博与迷宫 / 周末重看清单 | 封面拼贴、专题详情、添加/移除作品与新建专题 |

---

## 4. 原生能力降级说明

在浏览器预览模式下，所有依赖 Windows Electron 主进程、本地系统集成或外部账号的功能均显式返回带 `[AI Studio 浏览器预览模式]` 标识的降级状态，不静默伪造成功：

- **本地文件系统与外壳**：`app:openFolder`、`app:relaunch`、`app:openExternal`、`resources:open`、`data:chooseBackupFile`、`data:restore` 明确提示仅在 Windows 桌面 Electron 应用中可用。
- **TMDB 在线元数据与凭据**：`hasMetadataApiKey` 恒为 `false`、`metadataCredentialState` 为 `missing`；`metadata:verifyKey` / `saveKey` / `clearKey` / `search` / `candidate` / `seasons` / `refresh` 不使用任何真实或假密钥；可通过「手动添加」完整体验建档、编辑、评分与专题流程。
- **夸克网盘网页登录 / 官方工具 / 同步**：`quark-web:*`、`quark:*`、`quark-sync:*` 明确标识为浏览器预览不可用，不产生任何真实网络登录请求。
- **应用内更新下载与安装**：`updates:check` / `download` / `install` 明确标识仅在已打包桌面应用中执行；更新偏好切换可本地预览。
- **数据备份与导出**：`data:createBackup`、`data:exportJson`、`data:exportForTv` 在隔离临时目录下执行真实 `BackupService` 逻辑，不触碰真实用户目录。

---

## 5. 环境限制与待真机/桌面验证事项

AI Studio 云端容器为 Linux Headless 环境，**无法**替代以下原生端验收：

1. **Windows 真实 Electron 窗口**：DPAPI（`safeStorage`）凭据加密升级、`contextIsolation` / `sandbox` / 生产 CSP、系统 DPI 缩放、Segoe UI / 微软雅黑字体渲染、原生菜单与 NSIS 安装包验收（需在 Windows Runner / 实机执行 `pnpm test:desktop` 与 `release.yml`）。
2. **真实外部账号与网络链路**：真实 TMDB API Key 搜索/选图/刷新、真实夸克账号网页登录持久化与目录递归同步、GitHub Release 及镜像更新签名校验。
3. **Android TV 原生端**：`android-tv/` Java 代码、libVLC 播放内核、遥控器焦点与长虹电视实机解码表现均未在本次变更中修改，仍需通过既有 Android TV 工作流与实机验证。
