# 接手入口：OpenScope Android 0.5.4

**当前要求（2026-10-05，0.5.4 / code 23）：**小红书手机和平板均恢复原 `PlatformBrowser`，不再进入 Flutter 图集；`ReadingPolicy.useNativeDetail/usePhoneDetail` 只允许知乎，严格 XHS URL 解析及旧提取器保留。搜索、登录、网页 Blob/HTTPS 图片保存桥没有改动。当前模拟器小红书有效登录会话仍需补测，不能用旧图集 fixture 宣称官方页面图片预览/保存已完成线上验收。

知乎正文尾部惰性挂载 `ReaderCommentsSection`，`ZhihuCommentsClient` 复用现有签名服务读取回答/文章根评论、分页与点击展开的子回复。桥只传公开显示 DTO 与受限 offset，父评论 ID 必须来自已加载列表。评论只读，发评论/点赞等平台写操作回官方页。B站独立 `bili_detail_player/controls` 将齿轮拆成播放速度、画质、弹幕三个 Material 3 弹层入口；画质仍走普通 durl，保留位置、倍速、播放/暂停状态，平台回落时显示实际值。基础滚动/顶部/底部弹幕来自真实 XML，最多 4,000 条、8 条显示轨道；未接完整 protobuf 分段、字幕或高级弹幕。

B站画面右半上下滑调整 `STREAM_MUSIC` 系统媒体音量，左半上下滑调整当前 Activity 的 `window.screenBrightness`，不改系统全局亮度或申请写设置权限。触摸开始时锁定左右侧，避免滑过中线时变成另一种调整；最低亮度为 5%。控制栏独立处理触摸，单双击与水平寻进度保留。抖音继续使用旧控制布局与手势，不默认启用 B站左右侧调整。

新增入口：`ZhihuCommentsClient.kt`、`reader_comments.dart`、`bili_player_options.dart`、`BilibiliVolumeGesture.kt`、`BilibiliBrightnessGesture.kt`、`BilibiliDanmaku.kt/View.kt`。验证结果、限制与包信息以 [0.5.4 记录](docs/release-0.5.4.md) 为准。正式目录 `D:\OpenScope`，LiteTale 只读；禁止 clean 或批量删除。下方版本均为历史状态，不能覆盖这次小红书回退决定。

0.5.4 已发布 GitHub Release：126 项 JVM、40 项 Flutter、analyze、双 ABI Release 构建与签名校验通过；Lint 0 错误 / 46 警告。Debug 手机/平板与横屏手势探针通过，知乎真实评论及展开回复已查看。最终 x86_64 Release 覆盖安装成功（1703ms），内容库进入知乎/B站和速度选择已查看。ARM64 包 `artifacts/OpenScope-0.5.4-arm64-v8a.apk`，30,081,551 字节；签名和包名沿用旧版，可覆盖安装。Release 端其余播放器交互与有效小红书会话下的预览/保存仍待设备验收。

---

以下为 0.5.3 及之前的历史记录。

**当前交付（2026-10-05，平板专用详情）：**用户已授权 Bilibili、知乎和小红书平板原生界面，原先“三者平板保留 WebView”的限制已撤销。三者严格内容路由改用 `useNativeDetail`，宿主 bootstrap 增加 `tablet`。竖屏依照用户 B站截图采用视频/图集在上、正文/简介评论在下的单列；横屏才启用平台分栏。不能只凭 900dp/1000dp 宽度判定分栏，还必须满足当前窗口宽大于高，否则 1067×1600 平板竖屏会回归怪异双栏。

0.5.3 / code 22 沿用旧签名，ARM64 APK 为 `artifacts/OpenScope-0.5.3-arm64-v8a.apk`。最终 Verify、106 项 JVM、33 项 Flutter 和 analyze 通过，Lint 0 错误 / 44 警告。Debug B站探针实测平板单/双击、左右寻进度、沉浸横屏及真实系统返回，确认同一原生播放器；最终 Release 覆盖安装后从原内容库进入 B站和知乎原生页，横竖屏、真实播放/评论/正文/配图已亲自查看。小红书线上探针返回 `LOGIN_REQUIRED`，仅布局和图集状态 fixture 已通过，不能宣称其登录后端到端已验收。完整证据和哈希见 [0.5.3 记录](docs/release-0.5.3.md)。

主要入口为 `flutter_detail/lib/bili_detail.dart`、`reading_detail.dart` 及对应 Kotlin Activity；B站 `playerKey`、阅读器 `readerKey/galleryKey` 用于重排保留状态，不要移除。应用外壳仍是 Compose，每次详情独立按需引擎；没有新增稳定公开 API、全外壳迁移或目标真机 FPS 保证。继续工作目录 `D:\OpenScope`，LiteTale 只读；未提交、推送或发布。下方 0.5.2 及更早条目为历史状态。

**前一阶段（2026-10-05，0.5.2 抖音原生视频）：**按当时设备范围，普通 `/video/{id}` 详情在手机和平板均改为 Flutter Material You + Android Media3。Bilibili、小红书和知乎当时只在手机接管详情，平板保留原官方 WebView。长视频沿用 B 站的单击显示控制、双击暂停/播放与水平寻进度；短视频单击暂停/播放、循环、上下切换本次搜索的真实观看队列，不伪造推荐流。宽屏长视频使用播放器/内容双栏。账号操作与评论使用官方子页面，保留播放器。

最终 Verify 成功（106 项 JVM、28 项 Flutter、20+10 组抖音和 7 组小红书 JS；Lint 0 错误 / 44 警告）。Debug 开发探针覆盖手机/平板长短视频、单双击、左右寻进度、短循环/真实队列和沉浸横屏/系统返回；Release 另验覆盖安装、实际短视频/详情模式、本地收藏/稍后看和官方页返回。ARM64 包 29,848,267 字节，版本 0.5.2 / code 21，签名沿用旧版，路径 `artifacts/OpenScope-0.5.2-arm64-v8a.apk`。两条公开视频的四组首帧为 24–28 秒，尚未测目标真机帧耗时/耗电/蜂窝风控；小红书已登录图文仍待补。完整矩阵、截图、哈希和下一步见 [0.5.2 记录](docs/release-0.5.2.md)；早期测试失败与 QEMU 宿主崩溃记录保留，不能当成最终验收结论。

详情从本机官方页面自己发起的匹配响应或严格匹配的 DOM 读取；观察到的详情响应域同时包含 `www.douyin.com` 和 `www-hj.douyin.com`。结束、失败或取消后销毁取数 WebView，签名媒体 URL 留在 Kotlin，计数缺失不补零。播放量使用现有 SQLite 的独立 `views` 字段，不能放入互动计数白名单；详情端掩码为 0 的播放量不展示。手机长短视频已实际播放，首次加载仍有官方网页与网络开销；完整验收、包信息与未验证项以 [0.5.2 记录](docs/release-0.5.2.md) 为准。未提交、推送或上传新版。真实工作目录仍为 `D:\OpenScope`，不要改聊天目录旧副本；LiteTale 只读。

**2026-10-04 小红书与知乎手机阅读：**按用户“必要功能、交互流畅、与 Bilibili 风格一致”的授权，新增 Flutter Material You 图文阅读器，宿主 0.5.1 / versionCode 20。最小设备宽度 1–599dp 的小红书笔记、知乎回答/文章从搜索或内容库进入 `ReadingPhoneActivity`；平板保留原 WebView，B 站播放器及手势维持 0.5.0。正文惰性渲染、图片轮播/缩放/相册保存、字号、本地收藏/稍后看与分享已接入；评论、远端账号操作和小红书视频走保留阅读位置的官方子页面。Kotlin 负责取数、会话与存储，Dart 只接收公开正文 DTO，不能用搜索摘要冒充全文。

最终 Verify、97 项 JVM 测试、10 项 Flutter 测试及 7 组小红书 JS fixture 通过。x86_64 Release 覆盖安装、知乎真实正文与 5 张配图、图片缩放/实际 JPEG 保存、官方页返回、深浅色、横屏和平板路由已复查。当前模拟器小红书返回 `LOGIN_REQUIRED`，登录后真实提取与保存仍需补测；未测目标真机帧耗时/内存/耗电，不宣称 60/120 FPS。沿用旧签名，ARM64 包约 29.69 MB；未提交、推送或发布新版。完整证据、包哈希及下一步见 [0.5.1 验收](docs/release-0.5.1.md) 和 [Flutter 模块](flutter_detail/README.md)。工作目录仍是 `D:\OpenScope`，不要改聊天目录的旧副本。

**2026-10-04 播放手势补充：**B 站手机原生播放器使用画面单击显示进度条/底部控制、双击暂停/播放、左右滑动预览目标时间并在松手时跳转。显式按钮和进度条独立处理触摸；横屏按钮命中采用视图内部坐标。`BilibiliPlayerView` 与 `BilibiliSeekGesture` 为实现入口；开发用 `BiliPlayerGestureProbe` 经真实 Flutter 平台视图注入触摸检查，最终结果见 0.5.0 验收，不要只凭 JVM 单测宣称手势已通过。

**2026-10-04 Bilibili 手机原生详情：**按用户参考图接入 Flutter Material 3 / Material You 手机详情页，取数复用 Kotlin Cronet，视频由 Android Media3 播放。设备最小宽度小于 600dp 的普通 B 站视频进入新页面；平板、登录和其他平台保留既有路线。真实详情、推荐、评论及 MP4 播放已在模拟器读通，横屏全屏隐藏系统栏，系统返回恢复竖屏。本地收藏/稍后看复用原数据库；关注/点赞/投币/平台收藏/发送弹幕在官方子页面确认，返回保留播放器。最终验收、APK 与限制见 [docs/release-0.5.0.md](docs/release-0.5.0.md)。未推送或发布此版。后续先读 `flutter_detail/README.md` 和下面的四平台交接，再继续其他平台；不要误改聊天旧目录。

**2026-10-02 Flutter 统一内容页面方案（历史）：**当时用户要求评估四平台自建 Flutter 页面，并交接给 6.1sol，仅新增方案。2026-10-04 已按新授权实施 B 站手机视频以及小红书/知乎手机阅读；[Flutter 页面方案与 6.1sol 交接](docs/flutter-native-pages-handoff-6.1sol.md) 中注明日期的旧能力表保留为基线，最新状态以上方和 0.5.1 验收为准。真实工程为 `D:\OpenScope`。

**2026-09-28 底栏连续动效与深色文字：**0.4.14 使用 `versionCode=18`。底栏运动状态提升到应用主界面，极简首页与普通页面切换时不再重置；前缘和后缘按 LiteTale 的曲线分别移动。深色模式的正文与默认图标改为中性白，不再随动态配色泛绿。58 项单测、Lint、Release 构建及手机/横屏平板模拟器录屏检查通过；ARM64/x86_64 包和校验值见 [docs/release-0.4.14.md](docs/release-0.4.14.md)。

**2026-09-28 底栏点击反馈与背景模糊：**0.4.13 使用 `versionCode=17`。移除导致整列灰色矩形的默认点击涟漪，底栏接入 Haze 1.6.9 实时背景模糊，页面可从底栏下方滚过且末尾仍可完整查看。Haze Apache 2.0 许可内置于 APK 的“来源与许可”；LiteTale 保持只读。58 项单测、Lint、Release 构建及手机/平板尺寸视觉检查通过；ARM64/x86_64 包及校验值见 [docs/release-0.4.13.md](docs/release-0.4.13.md)。

**2026-09-28 极简首页图标与主题、底栏动效：**0.4.12 使用 `versionCode=16`。四平台图标占满图标位并去掉灰色外环，首页右上角可一键切换深浅色；底栏增加流动选中动效和半透明背景。LiteTale 只读参考，未修改。58 项单测、Lint、Release 构建和模拟器深浅色视觉检查通过；ARM64/x86_64 包及校验值见 [docs/release-0.4.12.md](docs/release-0.4.12.md)。

**2026-09-28 小红书网页保存图片与浏览检查：**0.4.11 使用 `versionCode=15`。小红书网页内“保存图片”生成的临时 Blob 通过限定来源的 WebView 通道写入系统相册，普通 HTTPS 图片下载也接入；正常浏览取消每 1.5 秒的登录扫描。58 项单测、Lint、Release 构建与模拟器离线 Blob→相册字节一致探针通过；真实已登录页面与流畅度改善仍需真机验收。ARM64/x86_64 包和校验值见 [docs/release-0.4.11.md](docs/release-0.4.11.md)。用户提供的 XT 项目已作为后续大屏交互参考记录；公开仓库网页仅列出 README，未见源码。

**2026-09-24 刷新按钮移除：**0.4.10 使用 `versionCode=14`。内置网页不再显示右上角刷新悬浮按钮，错误提示改为返回重试；视频全屏入口和系统返回行为保持 0.4.9 的实现。Verify 通过 58 项测试，x86_64 APK 在模拟器覆盖安装；本次模拟器 DNS 故障未能复测平台内容。ARM64 与 x86_64 安装包、校验值见 [docs/release-0.4.10.md](docs/release-0.4.10.md)。

**2026-09-24 内置网页全屏与导航：**0.4.9 使用 `versionCode=13`。移除占高的原生网页顶栏，普通页面只保留角落里的刷新；手机视频页可从右下角进入横屏全屏，全屏不显示退出按钮或任何 OpenScope 悬浮控件，系统返回键/手势退出并恢复先前方向。平板视频横屏也隐藏系统栏。最终 x86_64 APK 在模拟器验收手机进入/退出及平板横屏；ARM64 与 x86_64 安装包、校验值及限制见 [docs/release-0.4.9.md](docs/release-0.4.9.md)。

**2026-09-24 手机布局与本地 APK：**0.4.8 使用 `versionCode=12`。普通搜索首页两处四平台按钮均改为单行四等宽，不再裁切第四个抖音按钮。抖音独立视频页隐藏桌面侧栏和站内顶栏，互动区四项等宽、转发图标对齐；最终 x86_64 APK 在模拟器验证竖屏、横屏及退出恢复。BewlyBewly 原版扩展在 Android WebView 中实测无法直接运行，按用户决定不内置。ARM64 与 x86_64 APK、校验值及限制见 [docs/release-0.4.8.md](docs/release-0.4.8.md)。

**2026-09-23 知乎与抖音手机页面修复：**0.4.7 使用 `versionCode=11`。知乎首页双栏改为手机单列，发想法区域与互动栏换行；抖音精选列表改为单列，独立视频页和视频弹层限制到视口宽度，视频页可从 App 顶部进入横屏全屏并退出。x86_64 Release 在模拟器完成竖屏、横屏和返回验收；APK 与限制见 [docs/release-0.4.7.md](docs/release-0.4.7.md)。

**2026-09-23 B 站手机视频页修复：**0.4.6 使用 `versionCode=10`。手机页面把 B 站视频页的双列内容改为单列，限制播放器宽度，并覆盖滚动后 `data-screen="mini"` 的固定定位，避免视频盖住评论。顶部“全屏”切到横屏沉浸式播放；退出按钮和系统返回键恢复先前方向及系统栏。模拟器视觉验收、构建与 APK 信息见 [docs/release-0.4.6.md](docs/release-0.4.6.md)。这只针对 B 站视频页，其他平台手机页面仍需逐站验收。

**2026-09-23 网页适配版：**0.4.5 使用 `versionCode=9`，设置可选手机页面或平板页面；两种模式均打开官方电脑网页，手机模式按设备宽度与较大字号适配，平板模式保留宽布局。登录与后台搜索维持兼容路径。验收见 [docs/release-0.4.5.md](docs/release-0.4.5.md)。

**2026-09-23 发布版：**0.4.4 使用 `versionCode=8`、`versionName=0.4.4`，保留 0.4.3 的功能并修复极简首页 dock、深色文字和状态栏对比度。已发布到 GitHub Release `v0.4.4`，详见 [docs/release-0.4.4.md](docs/release-0.4.4.md)。

**2026-09-23 UI / 热搜更新：**0.4.3 增加小红书官方网页热词读取路线（已登录端到端尚未验证），未取得热词时可打开官方页面；设置可开启极简首页，仅保留品牌、搜索框和单行四个平台标识。普通首页在四个平台均验证登录后将“你的内容来源”收成右侧可展开入口，顶部右侧重复的“账号”已移除。验收见 [docs/release-0.4.3.md](docs/release-0.4.3.md)。

**2026-09-23 抖音登录态实测：**改进官方搜索页卡片解析与登录状态识别后，模拟器 App 内已显示抖音“已登录”。仅勾选抖音，搜索“iPhone”返回 16 条相关视频（6185ms），含标题、作者、封面和点赞数；搜索“Android”返回 15 条但明显偏题，系官方 WebView 页面实际内容，不可称为稳定相关搜索。最新详情和 APK 见 [docs/release-0.4.2.md](docs/release-0.4.2.md)。

**2026-09-23 后续更新：**源码与 APK 已升级到 0.4.1。四平台官方图标、左侧缩略图和更清晰的结果/收藏卡片已实现；发布与互动数据按平台实际字段显示。最新记录见 [docs/release-0.4.1.md](docs/release-0.4.1.md) 与 [docs/brand-assets.md](docs/brand-assets.md)。下方 0.4.0 与 0.3.0 条目均为历史记录。

**2026-09-23 更新：**当前工作分支为 `codex/siye-android-parity`，绝对目录 `D:\OpenScope`。本地 APK 为 `artifacts/OpenScope-0.4.0-arm64-v8a.apk`，最新完整验收见 [docs/release-0.4.0.md](docs/release-0.4.0.md)。0.4.0 加入 SiYe 对照中的内容库、热搜、结果工具、B 站收藏有限导入和默认关闭的抖音实验入口。54 项 JVM 测试、lint 与 Release 构建通过；模拟器覆盖安装成功。当前修改尚未推送或发布。以下 0.3.0 记录仅为历史状态，尤其“Douyin 已砍”已被本轮实验入口取代；抖音已登录搜索仍未经验证。

## 0.3.0 历史交接记录

更新时间：2026-09-15。绝对工作目录：`D:\OpenScope`。项目已从 C 盘迁移到此目录。

## 当前交付

本轮交付已改名为 OpenScope，移除好问题 hero 与建议内容。搜索列表每个平台初始显示 3 条，More 每次优先从已加载缓冲追加 3 条；返回搜索列表保存滚动位置。Bilibili 的未登录与已登录状态已区分，不再把未登录状态标成匿名或宣称无需登录。公开 Release 标签为 v0.1.1，源码与 APK 的内部 versionName 仍为 0.3.0。

APK 为 `artifacts/OpenScope-0.3.0-arm64-v8a.apk`，10,434,637 bytes（10.43 MB），versionCode 3。Release 使用与旧版相同的内部测试 debug 签名，可覆盖安装；不要写成已安装到用户真机。当前模拟器为 `emulator-5580`，0.3 x86_64 Release 已成功覆盖安装并启动，versionCode 3 / versionName 0.3.0 已核实；主页截图见 `artifacts/openscope-release-home.png`。

先读 [docs/release-0.3.0.md](docs/release-0.3.0.md)，这是最新验收记录；上一版记录保留在 [docs/release-0.2.0.md](docs/release-0.2.0.md)。更早的性能样本见 [docs/build-verified.md](docs/build-verified.md)，不能标成 0.3.0 实测。

## 验证与设备证据

```powershell
pwsh -File .\scripts\build-local.ps1 -Target Verify
```

Verify 成功，耗时 1m46s；31 项 JVM 单测通过、0 失败，lint 为 0 error / 22 warnings。脚本使用配置好的 JDK、Android SDK 与 Gradle wrapper，不运行 clean，也不删除文件。

开发模拟器 Release 强停后单次 `am start -W` 的 TotalTime 为 2080 ms，未达到冷启动目标。Bilibili 搜索实际返回 20 条耗时 3684 ms，仅为一次观察值，不是性能承诺。返回前后同一条卡片 bounds 均为 `[100,295][550,358]`；More 使用已加载缓冲，没有第二次请求。以上均为模拟器证据，尚未完成用户真机安装、真实账号登录或认证后的端到端验收。

## 关键实现

- `ui/AppIcons.kt`、`ui/ThemePreferences.kt`、`ui/Theme.kt`、`ui/SettingsScreen.kt`、`ui/MediaSearchApp.kt`：OpenScope 外观与设置导航。SharedPreferences 只存外观偏好，选择预设关闭系统动态色。
- `core/BrowserProfile.kt`、`ui/PlatformBrowser.kt`、`assets/browser/desktop-viewport.js`：Bili/XHS 官方 WebView 桌面 UA、HTTPS 地址规范化、查询参数保留、1200 CSS px 视口与缩放。必须保留 MATCH_PARENT 的原生布局参数，否则模拟器 CSS 100vh=0，导致小红书侧栏坍塌。脚本不读取表单或 cookie，也不绑定原生桥。
- `session/SessionStore.kt`、`bilibili/BilibiliAdapter.kt`、`SearchViewModel.kt`：账号 scope 扫描、官方认证校验与持久化凭证指纹；Bili `SESSDATA` 与 `nav.isLogin` 联合验证。仅凭 cookie 存在不能宣称已登录。
- 小红书改走官方网页 DOM 搜索路线，不移植私有签名；修复官方 `search_result` 跳到 HTTP 导致白屏的问题，升级 HTTPS 并保留参数，未登录时正确展示 App 内登录入口。真实账号登录/认证后 XHS 卡片与分页仍待用户手机验证，不能声称端到端成功。
- `scripts/inspect-webview.ps1`：仅用于开发模拟器的可见页面检查，ADB/CDP 不属于终端用户流程。

## 后续优先级

1. V1：用户使用已有账号完成 Bili/XHS/知乎登录，验证 cookie 作用域、服务端认证、杀进程、重启、切网和失效恢复。不读取或代填真实凭证；官方挑战交给用户。
2. V2/V5：先在用户手机验证小红书官方网页关键词提交、卡片和分页恢复，再决定是否需要其他取数方案。原生聚合私有签名仍未移植。知乎 3 个签名固定向量通过不等于真实搜索成功。
3. V3：同账号、同查询在家宽和蜂窝网记录成功/挑战/限流。Bili 已有至少 3 秒间隔、60 秒挑战暂停和无自动重试策略；稳定性无保证。
4. V4：目标真机实测新版 APK 安装、冷启动、热态新搜索、内存与耗电。旧性能只见 `docs/build-verified.md`，不要标成新版结果。
5. 需要正式分发时安排私有签名；当前 APK 是内部测试包。不得声称 Cronet 与 Chrome 的所有 TLS 指纹完全相同。

## 必须遵守

- 禁止批量或递归删除文件/目录，不执行 clean。
- 保留 Android 原生、无 PC/Termux/root、Material You、三个平台已有账号的前提。Douyin 已砍。
- 本工作目录文件尚未形成正式提交，不能假称已提交或推送。
- 当前未完成用户真机安装，不能写成已真机安装。
- 若以后委派 dsh，写明绝对目录、范围、验收与产物；按用户提供的新版桥首行、交接记录、桥复核检查，不直接采信代理自述。
