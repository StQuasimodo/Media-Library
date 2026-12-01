# My Cinema TV 前端验收

电视端沿用 Windows 的视觉层次。影片海报与横图铺在内容层，片名占首屏的主要阅读位置。导航、筛选和播放控制使用轻量原生玻璃，靠半透明渐变、亮边和圆角与画面分层。

| 区域 | 验收要点 |
| --- | --- |
| 首页 | 遥控器换焦后，片名与影片横图同步更新。上一张横图保留到新图解码完成，快速反向时沿当前画面过渡。 |
| 影视库 | 固定分段平分宽度并居中。滑块持续移动，切换时内容保持可见。遥控器下键进入网格，手机可直接点击两个分段。 |
| 海报与系列 | 海报保持 2:3。舒适模式展示片名和元信息。仅海报模式保留无障碍片名及缺图文字。打开系列后可返回原文件夹。 |
| 搜索、筛选与操作菜单 | 搜索支持收藏片名和键盘输入。筛选和排序紧邻工具栏，按返回键回到对应控件。 |
| 详情 | 首屏横图尽量露出，标题及播放入口靠下。滚动时混合小尺寸的内存模糊图，片名随进度移动。 |
| 播放器 | 时间轴与播放、选集、音轨和字幕集中在底部。画面渐隐保护控制区可读性。 |
| 减少动效 | 同时响应应用设置和系统动画比例，保留焦点环、亮边和选中状态。 |

## 视觉对照

两版截图使用 API 22 原生界面，分辨率为 1280 × 720。首页与影视库来自同一组隔离收藏和本地影视样本。四个样本共用一张横图用于比较布局。详情与播放使用独立的验收用例。原生玻璃通过渐变和边缘高光实现，播放器视频仍使用硬件支持的原生 Surface。低内存设备的显示表现以真实电视验收为准。

| 场景 | 0.3.6 | 0.3.7 界面 |
| --- | --- | --- |
| 首页 | [升级前](../artifacts/product/2026-12-01-tv/before-home.webp) | [升级后](../artifacts/product/2026-12-01-tv/home.webp) |
| 影视库 | [升级前](../artifacts/product/2026-12-01-tv/before-library.webp) | [海报墙](../artifacts/product/2026-12-01-tv/library.webp) · [系列文件夹](../artifacts/product/2026-12-01-tv/folders.webp) · [仅海报](../artifacts/product/2026-12-01-tv/dense.webp) |
| 详情 | [升级前](../artifacts/product/2026-12-01-tv/before-detail.webp) | [同场景升级后](../artifacts/product/2026-12-01-tv/detail-motion.webp) · [下滑后](../artifacts/product/2026-12-01-tv/detail-scroll.webp) · [有图作品](../artifacts/product/2026-12-01-tv/detail.webp) |
| 播放器 | [升级前](../artifacts/product/2026-12-01-tv/before-player.webp) | [升级后](../artifacts/product/2026-12-01-tv/player.webp) |

视觉证据来自实际运行的 APK。API 22 原生用例采到了背景和分段滑块的反向过渡，触屏可切换视图，方向键可从工具栏进入网格，返回时能恢复同一文件夹。 [原生界面与动效证据](https://github.com/StQuasimodo/Media-Library/actions/runs/46572859647)

两档 Android 5.1 模拟器分别以 1280 × 720／96 MB 堆和 1920 × 1080／64 MB 堆通过搜索、筛选、504 部作品的遥控器浏览，以及进程和设备重启回归。 [模拟器回归](https://github.com/StQuasimodo/Media-Library/actions/runs/46571952478)

播放器原生测试确认触屏点按唤出操作、播放保持进行，并在返回键收起控制栏后验证真实快退，时间由 31.572 秒移到 21.572 秒。 [播放器交互证据](https://github.com/StQuasimodo/Media-Library/actions/runs/46575687164)

发布用的签名 APK 在 API 22 上完成 17 项界面检查、37 项动效检查及播放、字幕、夸克 WebDAV、收藏和升级回归。升级验证使用同一签名并检查加密凭据、人工匹配和保留的续播进度。 [发布构建及验证](https://github.com/StQuasimodo/Media-Library/actions/runs/46575687164)
