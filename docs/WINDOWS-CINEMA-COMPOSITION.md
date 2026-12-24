# My Cinema 第二轮视觉重构

Windows 首页沿用本轮之前的整屏主视觉。最近收藏海报轨道位于横图内，专题和想看在主视觉下方。第二轮的新构图用于影视库与详情页。 [原首页设计](../artifacts/product/2026-12-01-composition/before-home-1440.webp)

## 界面研究

| 对照 | 实际界面的做法 | My Cinema 的取舍 |
|---|---|---|
| PS5 | 专注对象带动整个空间。系统控件悬在当前体验之上，方向键移动时选中项位置清楚。 | 横图随海报焦点换片，控制组悬浮，固定海报槽位。 [官方界面演示](https://blog.playstation.com/2020/10/15/first-look-playstation-5s-next-generation-user-experience/) |
| Apple TV | 《晨间直播秀》的整幅作品画面与片名锁定阅读重心，片单仍在屏幕底部露出。清晰的选中状态与底层影像保持层次。 | 详情横图延伸至导航，资料在片名与主操作下方随滚动展开。 [Apple TV App 界面](https://www.apple.com/apple-tv-app/) · [Liquid Glass 官方示例](https://www.apple.com/newsroom/2025/06/apple-introduces-a-delightful-and-elegant-new-software-design/) |
| Infuse | 官方《广告狂人》详情示例把片名、清晰度、音轨规格、主入口和分集集中在同一个阅读方向。 | 详情首屏显示实际关联的资源规格，下方优先放季集，再展开资源和演职员。 [Infuse 界面](https://firecore.com/infuse) |
| Plex | 官方的《Mandy》电视画面让环境光色延续海报主题，演职员使用横排头像，资料密度随着阅读深度变化。 | 影片自身的颜色延伸到页头，演职员横列与收藏记录分区，筛选和整理保持可达。 [Plex 界面](https://www.plex.tv/your-media/) |

## 实现前的高保真构图

影视库和详情页先用真实电影画面、海报和受控目录记录制作 1440 × 900 原型。原型使用项目的四层材质与 SVG。详情原型使用文字片名，运行时优先使用已缓存的官方 Logo。 [影视库构图](../artifacts/product/2026-12-01-composition/concept-library.webp) · [详情构图](../artifacts/product/2026-12-01-composition/concept-detail.webp)

第一版原型压缩了工具区和详情首屏的空白。实际运行复核后修正了 Logo 旁的无障碍文字意外可见、海报标题受旧样式隐藏和详情页短暂横向溢出的问题。

## 同收藏渲染对照

截图使用实际生产渲染器、独立 SQLite、同一批已缓存的 TMDB 素材与受控资源记录。作品名、公开艺术和表演者为真实样本，个人评分、观影记录和网盘链接为验收用数据。

| 页面 | 升级前 1440 × 900 | 升级后 1440 × 900 | 1920 × 1080 | 1024 × 680 |
| --- | --- | --- | --- | --- |
| 影视库 | [前](../artifacts/product/2026-12-01-composition/before-library-1440.webp) | [后](../artifacts/product/2026-12-01-composition/renderer-library-1440.webp) | [截图](../artifacts/product/2026-12-01-composition/renderer-library-1920.webp) | [截图](../artifacts/product/2026-12-01-composition/renderer-library-1024.webp) |
| 影片详情 | [前](../artifacts/product/2026-12-01-composition/before-detail-1440.webp) | [后](../artifacts/product/2026-12-01-composition/renderer-detail-1440.webp) | [截图](../artifacts/product/2026-12-01-composition/renderer-detail-1920.webp) | [截图](../artifacts/product/2026-12-01-composition/renderer-detail-1024.webp) |

- 影视库按作品、逐季和系列文件夹共用现有收藏。进入《绝命毒师》后显示分季收藏。返回原页恢复该作品的焦点，筛选取消恢复按钮焦点。 [分季顶层](../artifacts/product/2026-12-01-composition/renderer-seasons.webp) · [筛选浮层](../artifacts/product/2026-12-01-composition/renderer-filters.webp)
- 详情分别运行了有 Logo、有横图、资源规格、分集以及演职员的数据用例。资源规格来自目录文件名或手工记录。 [分集](../artifacts/product/2026-12-01-composition/renderer-detail-seasons.webp) · [演职员](../artifacts/product/2026-12-01-composition/renderer-credits.webp)
- Chromium 154 的对比条纹用例中，切换参考 SVG 后观察到边缘像素变化。实际导航上方停留与下滑时的采样也产生像素差异。减少透明度、高对比度和强制颜色使用实色底。 [材质采样](../artifacts/product/2026-12-01-composition/materials.json)

## Windows Electron 实际窗口

影视库与详情截图来自 GitHub Actions 上由 Electron `BrowserWindow` 启动的 Windows 应用。验收通过实际 preload、IPC 和 SQLite，使用隔离资料目录。三种窗口尺寸均通过图片加载及横向溢出检查。另验证了同剧分季、进入详情后返回所选海报、筛选下拉先于外层面板关闭，以及当前季和分集对应的资源。夸克登录和扫描使用受控服务。 [库页与详情验收](https://github.com/StQuasimodo/Media-Library/actions/runs/46677779498)

| 页面 | 1440 × 900 | 1920 × 1080 | 1024 × 680 |
| --- | --- | --- | --- |
| 影视库 | [截图](../artifacts/product/2026-12-01-composition/windows-library-1440.webp) | [截图](../artifacts/product/2026-12-01-composition/windows-library-1920.webp) | [截图](../artifacts/product/2026-12-01-composition/windows-library-1024.webp) |
| 影片详情 | [截图](../artifacts/product/2026-12-01-composition/windows-detail-1440.webp) | [截图](../artifacts/product/2026-12-01-composition/windows-detail-1920.webp) | [截图](../artifacts/product/2026-12-01-composition/windows-detail-1024.webp) |

恢复首页后，Windows 原生窗口再次通过三种尺寸的布局和焦点回归。使用同一批收藏在 Chromium 中与重构前逐像素对比，三个尺寸的首页首屏，以及 1440 × 900 的专题与想看区，截图均一致。 [1440 × 900](../artifacts/product/2026-12-01-composition/windows-home-1440.webp) · [1920 × 1080](../artifacts/product/2026-12-01-composition/windows-home-1920.webp) · [1024 × 680](../artifacts/product/2026-12-01-composition/windows-home-1024.webp) · [本次 Windows 回归](https://github.com/StQuasimodo/Media-Library/actions/runs/46682705694)

[项目设计规则](../.agents/skills/my-cinema-design/references/feature-composition.md)
