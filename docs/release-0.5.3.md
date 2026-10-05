# OpenScope Android 0.5.3 本地验收

Bilibili、知乎和小红书增加平板 Flutter Material You 内容详情；原先三者平板保留网页的限制已按用户最新指令撤销。B站竖屏依照用户参考图改为顶部播放器，下方简介/评论切换、作者、标题、操作、选集和推荐依次排列。横屏才分栏，不再把 1067dp 宽的平板竖屏误当宽屏双栏。抖音沿用 0.5.2，应用外壳、账号与内容库仍使用原 Compose 实现。

## 布局和状态

| 平台 | 平板竖屏 / 窄窗口 | 平板横屏宽窗口 |
| --- | --- | --- |
| Bilibili | 视频在上，简介/评论与信息、推荐在下；最大内容宽度 1024dp | 左侧播放器与信息，右侧推荐/评论独立滚动 |
| 知乎 | 作者、标题、正文和图片单列；正文最大 760dp | 正文阅读区与作者/统计/字号/本地操作侧栏分开 |
| 小红书 | 图集在上，正文在下；可滑动或点上一张/下一张 | 左侧图集，右侧作者/正文和本地操作 |

Android 进入详情时以 `smallestScreenWidthDp >= 600` 传入 `bootstrap.tablet`；Flutter 根据当前可用窗口重排。B站/小红书宽度至少 900dp、知乎至少 1000dp，且宽大于高时才分栏。竖屏始终单列。该标志在 Activity 建立时取得，因此从很窄分屏启动后再扩为平板窗口的设备归类尚需补测，不能声称所有多窗口路径已覆盖。

B站普通/全屏布局保留同一个 Android PlayerView 和 ExoPlayer；单击显示控制、双击暂停/播放、左右滑动预览并在松手时跳转，显式按钮仍单击操作。全屏使用整个沉浸横屏窗口，系统返回先退出全屏并恢复方向，不加常驻退出/刷新浮层。推荐浏览返回保留列表快照、滚动、选集和展开状态；评论按需取得。阅读器正文滚动与图集页码在横竖屏重排时保留，图片查看和保存沿用 0.5.1 的宿主实现。

受支持的严格官方内容链接从搜索和本地库进入原生页，其他内容及登录/挑战保留官方回退。Cookie、签名媒体地址和数据库写入仍留在 Kotlin，Flutter 只接收公开详情 DTO。平台点赞、关注、投币、评论和远端收藏继续在官方页确认；本地收藏与平台收藏分别标明。缺失统计不补零；不把搜索摘要当成正文。

## 实际验证

2026-10-05，API 35 x86_64 模拟器，平板模拟窗口为 2400×1600 与 1600×2400、density 240（最小宽度 1067dp）。Debug 开发探针与 minified Release 的人工 UI 检查分别记录；没有用 fixture 代替线上验证。

| 检查 | 结果 |
| --- | --- |
| Flutter | analyze 无问题；默认测试 33 项全部通过，其中新增 5 项平板测试，包含 1067×1600 及 1067×1100 竖屏、顶部安全区、1.3 倍文字、评论懒加载、推荐返回、正文滚动和图集页码保持 |
| Android JVM | 22 个 suite、106 项，0 失败/错误/跳过；严格路由包含 599/600/800/0dp 和无效链接回退 |
| 构建 | 最终 Verify 成功，1m40s，197 个 Gradle 任务；Debug、JVM、lint 和双 ABI Release |
| Lint | 0 错误、44 警告；并非零警告 |
| B站 Debug 实播 | 平板横屏和最终竖屏探针检查单/双击、左右进度、纵向不误寻进度、显式按钮和播放状态；横屏全屏与真实无障碍系统 Back 通过，同一播放器/视图保留 |
| B站最终竖屏 | 嵌入播放器实际边界 `[32,136][1568,1000]`，全屏 `[0,0][2400,1600]`；进度样例 60,000→102,000→60,000ms，`complete=true` |
| 知乎 Debug 在线 | 回答 `2086421048669501205` 取得 17 个正文块、238 字、5 张图片，`limited=false`；本次请求 1761ms，真实横屏/竖屏和滚动已查看 |
| 最终 Release | 覆盖安装成功，旧收藏、历史、主题设置保留；从原内容库点击B站进入 `BilibiliPhoneActivity`，真实视频/评论及横竖屏通过；从历史点击知乎进入 `ReadingPhoneActivity`，真实正文/配图及横竖屏通过 |
| 小红书 | 线上探针未取得可阅读样本，返回 `LOGIN_REQUIRED`（6797ms）；横竖屏、图集第2张与窄窗口重排仅由 fixture 测试确认，已登录真实图文/保存仍待补测 |

小红书 opt-in 布局截图使用 mock 作者/正文及图片错误占位，文件为 `artifacts/openscope-053-xhs-tablet-fixture.png`，不能称为线上图集截图。对应视觉探针曾在截图写出后挂起；已把截图编码放入 `tester.runAsync` 并显式卸载阅读器，最终单独运行 exit 0，日志 `tablet-visual-probe-run-03.log`。该文件不命名为 `*_test.dart`，不参与默认测试扫描；临时 CJK/图标 FontLoader 不进入 APK。

最终包本次单次模拟器覆盖安装 2.876 秒；安装后主界面 `am start -W` 报告 `COLD TotalTime=2298ms`。这是 Activity 启动记录，不是整页稳定绘制或搜索时延。没有达到原始冷启动 <0.5 秒、热搜索 <1 秒的完整验收；未测目标 ARM64 真机的帧耗时、掉帧、内存、耗电和蜂窝风控。本次也没有重复抖音线上矩阵或修改提取脚本，历史限制仍见 [0.5.2](release-0.5.2.md)。

## 最终 Release 截图

| B站平板竖屏 | B站平板横屏评论 |
| --- | --- |
| ![B站竖屏上下布局](images/openscope-053-bili-portrait.png) | ![B站横屏播放和评论分栏](images/openscope-053-bili-landscape-comments.png) |

| 知乎平板竖屏 | 知乎平板横屏 |
| --- | --- |
| ![知乎竖屏单列](images/openscope-053-zhihu-portrait.png) | ![知乎横屏正文和作者侧栏](images/openscope-053-zhihu-landscape.png) |

这些图为最终 Release 真实数据截图，均已人工查看；小红书 mock 图不混入此表。

## 安装包与交接

包名 `dev.mediasearch`，versionName `0.5.3` / versionCode `22`，minSdk 29、targetSdk 35。两个包均经 `apksigner verify`，沿用旧内部测试证书，可覆盖同证书旧版。仅本地构建，未提交、推送或发布到 GitHub。

| APK | 字节数 | SHA-256 |
| --- | ---: | --- |
| `artifacts/OpenScope-0.5.3-arm64-v8a.apk`（手机/平板，约 29.98 MB） | 29979335 | `4a38d2a0be64b84b666325a50ac190e7c5c31135c70a4163c8ab4433fffb2ae5` |
| `artifacts/OpenScope-0.5.3-x86_64.apk`（模拟器，约 31.76 MB） | 31759995 | `c9cc6e3df5b4b43ae2bb20445bda66e061b65a5d6de64268f241184b5d0b577f` |

证书 SHA-256：`583079a20081a1bedaf8c1fbdf93e92bf3cc3544e0f7246fef7b1625d9066a02`。

原始证据：`artifacts/tablet-053-verification.json`、`build-053-orientation-verify.log`、`flutter-053-orientation-analyze.log`、`flutter-053-orientation-tests.log`、`bili-053-final-portrait-gestures.log`、`bili-053-tablet-live-gestures.log`、`reader-053-zhihu-live.log`、`reader-053-xhs-live.log`、`release-053-final-install.json`、`release-053-final-*-ui.xml` 及签名日志。早期错误竖屏双栏截图和失败日志保留，不能当作当前版本图。下一步优先在有效小红书会话下验收真实图集/保存，并在目标手机、平板测连续播放/阅读、旋转、官方返回及帧耗时。

入口与桥见 [模块 README](../flutter_detail/README.md)、[6.1sol 交接](flutter-native-pages-handoff-6.1sol.md) 和根目录 HANDOFF。仍在 `D:\OpenScope` 工作，LiteTale 只读；不得执行 clean 或批量/递归删除。
