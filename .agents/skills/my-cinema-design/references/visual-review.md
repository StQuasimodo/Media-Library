# 阶段四视觉验收

2026 年 11 月 30 日。成对的桌面截图使用实际构建的前端、Chromium 154、隔离 SQLite 收藏和本地 TMDB 样本图。前后使用同一批收藏、相同影片和相同窗口。部分季度共用剧集海报，且样本包含一条缺图记录。Windows Electron 另用实际主进程、preload、SQLite 和应用图片协议回归缓存海报、横图、光晕以及缺图场景。

## 同场景对照

主对照为 1440 × 900。点击图片查看原始尺寸。图片按像素无损保存。

| 场景 | 升级前 | 阶段四 |
|---|---|---|
| 首页 · 黑客帝国 | [![升级前的首页](../../../../artifacts/product/2026-11-30/before-home.webp)](../../../../artifacts/product/2026-11-30/before-home.webp) | [![升级后的首页](../../../../artifacts/product/2026-11-30/home.webp)](../../../../artifacts/product/2026-11-30/home.webp) |
| 影视库 · 舒适浏览 | [![升级前的影视库](../../../../artifacts/product/2026-11-30/before-library.webp)](../../../../artifacts/product/2026-11-30/before-library.webp) | [![升级后的影视库](../../../../artifacts/product/2026-11-30/library.webp)](../../../../artifacts/product/2026-11-30/library.webp) |
| 详情 · 搏击俱乐部 | [![升级前的详情页](../../../../artifacts/product/2026-11-30/before-detail.webp)](../../../../artifacts/product/2026-11-30/before-detail.webp) | [![升级后的详情页](../../../../artifacts/product/2026-11-30/detail.webp)](../../../../artifacts/product/2026-11-30/detail.webp) |

| 交互 | 实跑截图 |
|---|---|
| 键盘焦点带出作品横图和海报光晕 | [影视库焦点](../../../../artifacts/product/2026-11-30/library-focused.webp) |
| 仅海报高密度视图 | [密集海报墙](../../../../artifacts/product/2026-11-30/dense.webp) |
| 锚定海报、带可见键盘焦点的菜单 | [右键菜单](../../../../artifacts/product/2026-11-30/context.webp) |
| 搜索结果层级 | [全局搜索](../../../../artifacts/product/2026-11-30/search.webp) |
| 详情下滑后的画面和标题 | [详情滚动](../../../../artifacts/product/2026-11-30/detail-scroll.webp) |
| 1024 × 680 下的工具栏和海报 | [窄窗口](../../../../artifacts/product/2026-11-30/library-1024.webp) |

## Windows Electron 原生窗口

以下截图来自 Windows 上启动的应用窗口。样本收藏包含两张缓存海报、一张缓存横图和一条缺图记录。完整原生截图还覆盖密集海报墙、右键菜单、滚动和不同窗口尺寸。 [升级前 Windows 运行](https://github.com/StQuasimodo/Media-Library/actions/runs/46387788256) · [阶段四 Windows 运行和完整截图](https://github.com/StQuasimodo/Media-Library/actions/runs/46390833585)

| 首页 | 影视库焦点 | 详情页 |
|---|---|---|
| [![Windows 首页](../../../../artifacts/product/2026-11-30/windows-home.webp)](../../../../artifacts/product/2026-11-30/windows-home.webp) | [![Windows 影视库](../../../../artifacts/product/2026-11-30/windows-library.webp)](../../../../artifacts/product/2026-11-30/windows-library.webp) | [![Windows 详情](../../../../artifacts/product/2026-11-30/windows-detail.webp)](../../../../artifacts/product/2026-11-30/windows-detail.webp) |

## 迭代记录

1. 基准中首页轨道标题横穿背景，影视库的排序和筛选像独立表单，详情页有几枚视觉权重接近的操作。第一轮将导航和操作按组悬浮，缩短轨道，压低资料区的容器存在感。
2. 第一轮实跑中，海报密度入口仅凭图标较难发现，暗场控制层的反射偏弱。第二轮加入可见的高密度开关，明确了选中态和控制边缘，并保留可通过鼠标、键盘使用的原生排序菜单。
3. 焦点截图显露出背景左侧的硬接缝，搜索截图中的标题与次要资料挨得太近。复核版给横图边缘加羽化，把搜索结果改为上下两行。Windows 动画回归同时发现 Chromium 会把 CSS 时间序列化为秒，修正单位转换后重测导航中间帧。

## 后续验收

| 场景 | 观察项 |
|---|---|
| 首页 | 同时核对明亮、暗色、缺图三个状态。移动焦点后核对背景、海报、片名和主要入口指向同一作品。短窗口首屏容纳主要入口。 |
| 影视库 | 用同一批数据切换舒适、高密度和系列文件夹。海报保持 2:3，舒适模式能读到资料，高密度保留可读名称和稳定热区。刷新、排序、筛选、系列归类与历史焦点可继续使用。 |
| 详情 | 首屏看到大幅横图和作品入口。下滑时背景柔化，文字与资料上移。验收本季横图、全剧横图和缺图三个状态。 |
| 搜索与菜单 | 从键盘和鼠标分别打开。检查焦点、滚动、选中、确认和 Escape 归位。选择器弹层在 Windows 上维持深色，并保留原生选择语义。 |
| 玻璃 | 用亮暗边界分别做实际截图。在同一帧图像上开关 SVG 滤镜，观察 3 px 边缘是否变化。检查开启高对比度或降低透明度时是否退回实色。 |
| 动效 | 验证快速切换后的焦点与最终状态。抽取过渡中间帧，检查控件与海报热区稳定。切换减少动效后复核。 |
| Android TV | 下一次实现时用 Android 5.1 / API 22 和遥控器核对焦点、字号与留边。播放器操作集中在底部视频渐隐区，缓冲提示贴近进度条，字幕区保持可读。实机上开启控制层前后比对丢帧和资源使用。 |

Windows 可运行 `pnpm test:desktop --visual-fixture` 使用仓库样本，或用 `pnpm test:desktop --artwork-dir <目录>` 指定自己的样本图。自定义目录使用 `matrix-poster.jpg`、`matrix-backdrop.jpg`、`fight-poster.jpg`、`fight-backdrop.jpg`。Chromium 的黑白及彩色条带对照验证了实际边缘像素变化。降低透明度、增强对比度和强制颜色均验证了实色回退。

此轮电视端交付设计 Token 和遥控器验收规范，现有播放器截图供下一轮比较。 [Token](tokens.json) · [现有 Android TV 控制层](../../../../artifacts/tv-player/0.3.4-alpha.1/controls.png)

## Android TV 原生界面

电视端已应用轻量材质，并同步使用背景过渡、等宽视图切换、海报密度、详情排版和播放器底部操作分组。后续改动以 API 22 的遥控器和触屏实跑作为界面验收。 [电视端截图与验收](../../../../docs/TV-FRONTEND-DESIGN.md)
