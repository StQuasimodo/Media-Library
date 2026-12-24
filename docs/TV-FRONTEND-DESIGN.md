# My Cinema TV 前端验收

## 与 Windows 1.3.3 同版构图

| 区域 | 双端共用布局 | 电视操作 |
| --- | --- | --- |
| 导航 | 左侧字标，中间四项主导航，右侧搜索、添加和设置 | 方向键移动，确认键执行。全局搜索关闭后恢复图标焦点。 |
| 首页 | 最近收藏与片名共用整屏横图，专题和想看从下一屏接续 | 方向键预览作品，确认键进入详情。「专题与想看」滚动到下方并移入焦点。 |
| 影视库 | 「按作品」「逐季」「系列文件夹」同排切换，搜索与筛选在海报上方 | 同剧可展开季目录。返回时恢复原海报。仅海报模式可关闭底部资料栏。 |
| 详情 | 横图、片名、简介及入口组成首屏，下方分季分集、系列作品、资源、演职员与观影记录 | 已关联的视频在首屏播放和续播，音轨、字幕、选集与版本紧邻播放键。 |
| 专题与设置 | 专题用拼贴海报与编辑排版。设置按元数据、夸克、外观、数据和关于组织 | 使用可见焦点、原生对话框和适合电视观看距离的文字及边距。 |

电视使用相同的内容层级，以原生半透明渐变和亮边实现玻璃控件。影院背景由本地位图和渐变组成。播放保留原生视频表面，媒体源、字幕、音轨和续播走原有入口。 [Windows 对照](WINDOWS-CINEMA-COMPOSITION.md) · [共用设计规范](../.agents/skills/my-cinema-design/references/feature-composition.md)

### 双端运行截图

Windows Electron 用 1440 × 900 窗口，Android TV 用 1280 × 720 的 API 22 模拟器。首页与详情使用同一张《沙丘 2》横图，详情使用同一官方片名 Logo。海报墙使用各端的隔离收藏样本，其中包含电影、剧集及同剧多季。

| 页面 | Windows 1.3.3-beta.1 | Android TV 0.3.8-alpha.1 |
| --- | --- | --- |
| 首页 | [整屏横图](../artifacts/product/2026-12-01-composition/windows-home-1440.webp) | [整屏横图](../artifacts/product/2026-12-03-tv-parity/home.webp) · [专题与想看](../artifacts/product/2026-12-03-tv-parity/home-curation.webp) |
| 影视库 | [影视库](../artifacts/product/2026-12-01-composition/windows-library-1440.webp) | [影视库](../artifacts/product/2026-12-03-tv-parity/library.webp) · [展开分季](../artifacts/product/2026-12-03-tv-parity/seasons.webp) · [系列文件夹](../artifacts/product/2026-12-03-tv-parity/folders.webp) · [仅海报](../artifacts/product/2026-12-03-tv-parity/dense.webp) |
| 详情 | [作品详情](../artifacts/product/2026-12-01-composition/windows-detail-1440.webp) | [作品详情](../artifacts/product/2026-12-03-tv-parity/detail.webp) · [续播与选集](../artifacts/product/2026-12-03-tv-parity/detail-playback.webp) |

[全局搜索](../artifacts/product/2026-12-03-tv-parity/search.webp) · [专题](../artifacts/product/2026-12-03-tv-parity/collections.webp) · [想看](../artifacts/product/2026-12-03-tv-parity/watchlist.webp) · [设置](../artifacts/product/2026-12-03-tv-parity/settings.webp)

签名 APK 通过 API 22 的 27 项界面、37 项动效、52 次实际遥控器按键、覆盖升级，以及播放、续播、双字幕和夸克受控取流回归。720p 与 1080p 模拟器另完成 504 部作品的浏览与重启检查。长虹 55D2S 实机尚未验收。 [签名 APK 验证](https://github.com/StQuasimodo/Media-Library/actions/runs/47145557023) · [双分辨率回归](https://github.com/StQuasimodo/Media-Library/actions/runs/47140574806) · [下载预览版](https://github.com/StQuasimodo/Media-Library/releases/tag/tv-v0.3.8-alpha.1)

## 0.3.7 历史视觉验收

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
