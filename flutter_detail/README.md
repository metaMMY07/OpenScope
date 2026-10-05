# OpenScope 原生内容详情模块

2026-10-05 更新，宿主版本 0.5.4 / code 23。正式工作目录 `D:\OpenScope`；聊天目录是旧副本。最新范围、实测与 APK 见 [0.5.4 验收记录](../docs/release-0.5.4.md)。抖音数据边界沿用 [0.5.2](../docs/douyin-video-data-052.md)，此前平板阶段见 [0.5.3](../docs/release-0.5.3.md)。

当前手机和平板 Flutter 详情覆盖 Bilibili 普通视频、知乎回答/文章及抖音普通视频。小红书已按用户要求全面恢复官方 `PlatformBrowser`，保持站内图片预览和网页保存通道；下方小红书提取器/图集说明仅记录保留的旧代码，不是当前入口。`bootstrap.tablet` 来自进入 Activity 时的 `smallestScreenWidthDp >= 600`。不支持的内容、非标准或无法确认的链接保留官方页。主界面启动时不预热 Flutter；每次详情按需建立独立引擎，关闭时销毁，没有改为共用常驻引擎。

0.5.4 的知乎新增 `lib/reader_comments.dart` 和 `ZhihuCommentsClient.kt`：在正文底部按需读取真实根评论，10 条请求分页、去重、失败保留已读列表与重试，点击展开真实子回复；写操作仍在官方页面。`openscope/reading/v1` 新方法 `comments(cursor,parentId?)` 返回 `items,cursor,hasMore`，只允许当前内容及已加载的父评论，不向 Dart 返回平台分页 URL。

B站新 `lib/bili_player_options.dart` 对应原生 `bili_detail_controls.xml` 的播放速度、画质、弹幕三个按钮。`play` 增加公开返回值 `qualities,speed,danmakuEnabled`；新方法 `speed(value)`、`quality(value,selection)`、`danmaku(enabled,selection)` 与 Android→Dart `playerOption`/`danmakuFailure`。画质沿用实际 durl 选项与账号权限，保留播放状态/位置/倍速。弹幕来自真实 XML，绘制/媒体 URL 都留在 Kotlin，发送弹幕仍走官方子页面。右半上下滑调系统媒体音量，左半上下滑调当前播放窗口亮度；水平寻进度和单双击手势保持，抖音旧布局不启用这些 B站专用调整。

平板详情根据当前可用窗口重新排版：B站宽度至少 900dp、知乎至少 1000dp，且整体窗口横屏、可用区域宽大于高时才分栏；不能用扣除顶栏后的区域代替整体方向，否则近方形竖屏会误判。B站竖屏视频在上，简介/评论及信息、推荐在下，内容最大 1024dp；横屏左侧播放/信息、右侧推荐/评论。知乎横屏正文与作者/操作侧栏分开，竖屏正文最大 760dp。播放器与正文滚动状态在重排时复用；B站全屏和返回必须保留同一原生播放器，不能重新创建 AndroidView。

`lib/main.dart` 按初始路由选择 B 站详情（默认路由）、`/reading` 阅读器或 `/douyin` 抖音详情。三个详情使用宿主传入的主题色与 Material 3 控件；抖音也使用同一套 Material You 色彩，原生 ExoPlayer 通过 Kotlin Platform View 显示。

## 小红书与知乎阅读

- `lib/reading_detail.dart`：惰性 Sliver 正文、作者/发布时间/可取得统计、18sp 默认字号、可选择文本、行距 1.65、最大 760dp 内容宽度；小红书先展示定高图集，知乎按正文顺序混排图片。刷新时保留已有正文；加载失败提供重试和官方页入口，不显示假全文。
- 图片查看支持翻页、双指缩放及 200ms 曲线双击缩放；当前图保存由 Kotlin 写入 MediaStore，实际完成后才提示成功。图片解码限制至 1440px，阅读器图片缓存限制为 32MiB；这些措施不能替代真机帧耗时验收。
- `reading/ReadingContent.kt`：`ReadingDetail`、正文块、图片和严格 URL/CDN 路由。桥不传 Cookie、网页原始树或会话字段。`reading/ReadingPhoneActivity.kt`：取数取消/超时、120 秒最多 6 项的进程内详情缓存、SQLite、相册和系统分享；缓存不是离线全文存档。
- `xhs/XhsDetailClient.kt` + `assets/browser/xhs-note-detail.js` + `XhsNoteParser.kt`：按需建立官方 WebView，串行读取当前笔记的匹配状态或限定详情 DOM，提取完成/失败后销毁这一个详情 WebView。搜索服务仍可能保留自己的分页 WebView，不能宣称整个进程没有后台网页。
- `zhihu/ZhihuDetailClient.kt` + `ReadingHtmlParser.kt`：复用现有 Kotlin 签名接口取得回答/文章的正文，以 jsoup 解析为不会执行网页脚本的块。表格、复杂公式和嵌入媒体明确提示官方页；受限正文显示说明，不补零计数、不沿用搜索摘要。
- `reading/ReadingOfficialActivity.kt`：登录、验证、评论及不支持内容的官方子页面。关闭后保留阅读器和图片轮播/滚动状态，官方验证成功通知重新取数。
- 本地收藏、稍后看与平台收藏不同；点赞、关注、发评论、远端收藏和小红书视频播放仅在官方页完成。

MethodChannel `openscope/reading/v1`，StandardMessageCodec，`schemaVersion=1`：

| 方法 | 输入/输出约定 |
| --- | --- |
| `bootstrap` | 公开 entry、宿主主题 ARGB、dark、tablet |
| `detail` | 可选 `refresh=true` → 有序 blocks/images、公开作者/时间/可空统计、limited/notice、本地标志 |
| `library` | `action=favorite/later` → 本地标志 |
| `saveImage` | 当前详情中的可信 CDN `url` → 完成后的成功状态；限制重复保存 |
| `share` | 用户点击后系统分享标题/官方内容 URL |
| `official` | 可选官方 `url` / `login` → 打开子页面；保留阅读状态 |
| `close` | 结束阅读 Activity，回到原列表 |

Android → Dart：`officialVerified`。`LOGIN_REQUIRED`、`CHALLENGE`、`RATE_LIMIT`、`UNSUPPORTED`、`PARSE`、`NETWORK` 等按既有失败类型展示，不在日志中输出敏感会话。知乎两条真实回答已读通；小红书当前模拟器会话过期，提取结构仅有 fixture 证据，登录后验收待补。

## 展示与服务

- `lib/bili_detail.dart`：顶部播放器、简介/评论标签、作者、展开标题/正文、真实统计、选集、相关推荐、错误与官方页面入口。评论按需加载；推荐为 SliverList。返回推荐前的视频时，使用本浏览会话的推荐快照，保留展开状态、选集和滚动位置，避免接口重排条目。
- `lib/detail_models.dart`：空字段、计数、时间、来自 Android 的主题色与图片来源校验。HDslb 图片旧 HTTP 链接在校验域名后升级为 HTTPS；不携带账号头。深色正文和默认图标保持中性白。
- `../app/src/main/java/dev/mediasearch/bilibili/BilibiliDetailClient.kt`：复用 Cronet 取详情、推荐、评论与普通 `fnval=0` 播放信息，失败分类，不制造计数。
- `BilibiliPhoneActivity.kt`：Flutter 宿主、请求取消与选择序号、平台视图、Media3 播放、横屏、数据库和系统分享。
- `BilibiliPlayerView.kt`：手机画面单击显示底部控制栏，双击暂停/播放；左右拖动显示目标时间，松手才跳转。保留播放/暂停状态；纵向滑动、多指触摸、取消事件和更换视频不会提交进度。进度条和底部按钮保留原有单击/拖动行为，横屏使用同一套手势。
- `BilibiliSeekGesture.kt`：进度边界和分段媒体位置换算。一次全宽滑动最多调整 120 秒，短视频按全长映射，可连续滑动或拖动进度条定位。
- `BilibiliOfficialActivity.kt`：官方登录/挑战/账号操作子页面。关闭后回到原 Flutter 页并恢复播放；认证成功后通知 Flutter 重新加载。
- `BilibiliPhonePolicy.kt`：手机/平板路由、官方视频 URL 与媒体 CDN 校验。登录数据、原始 Cookie 和签名播放地址留在 Android 层。

本地收藏/稍后看使用既有 SQLite；关注、点赞、投币、B站收藏、发送弹幕与楼中楼回复使用官方页面。Native UI 的计数不表示已经完成账号操作。普通 MP4 失败时保留官方播放入口；DASH、会员/付费、清晰度切换、弹幕覆盖与字幕尚未实现。

## 抖音详情与播放器（0.5.2）

- `lib/main.dart` 新增 `/douyin` 初始路由；`lib/douyin_detail.dart`、`lib/douyin_models.dart` 实现 Material 3 展示、长视频详情布局与短视频分页布局。宿主入口是 `DouyinVideoActivity`，桥为 `openscope/douyin_detail/v1`，播放器 Platform View 为 `openscope/douyin_player`。
- Compose 搜索结果传入本次查询的真实 Douyin 结果队列；Kotlin 按普通视频 URL 过滤并保留顺序，Flutter 去重并将当前条目定位到原结果位置。页面切换复用 Activity 内一个 ExoPlayer；短视频设为单条循环，长视频关闭循环。短视频上下滑动切换真实结果项，长短模式使用同一原生播放器和进度/控制组件。
- `DouyinDetailClient` 在临时官方 WebView 中读取匹配当前 ID 的详情；官方登录、验证和暂不支持的操作打开 `DouyinOfficialActivity` 子页面，返回后刷新当前详情。签名媒体 URL、ExoPlayer、播放请求和安全重定向检查都留在 Kotlin；MethodChannel 的详情 DTO 不包含媒体 URL。`views` 作为 `SearchItem.views` 和 SQLite 独立字段保存，不塞入互动计数 map。
- 已通过 28 项 Flutter 测试、`flutter analyze`、106 项 JVM 测试，以及 20 组详情提取和 10 组响应捕获 Node fixture。完整 Verify 成功，Lint 0 错误 / 44 警告，双 ABI Release 已构建；具体实播范围、包信息与限制见 [0.5.2 验收记录](../docs/release-0.5.2.md)。

API 35 x86_64 模拟器的四种实播配置都返回 `complete=true` 并显示首帧：

| 配置 | 短视频 `7692362378063272891` | 长视频 `7680556202438282546` |
| --- | --- | --- |
| 手机 411dp，深色 | 首帧 25,225 ms；时长 71,402 ms | 首帧 25,685 ms；时长 2,035,350 ms |
| 平板 1067dp，浅色 | 首帧 24,183 ms；时长 71,402 ms | 首帧 27,511 ms；时长 2,035,350 ms |

实际单/双击、左右寻进度、短视频循环与真实队列 next/prev、沉浸横屏和系统返回均通过。这些结果只覆盖该模拟器配置与两条公开视频，不代表真机、其他内容、搜索时延或通用风控表现，也不是 60fps 或帧时间保证；页面内观测的抖音详情响应不是稳定公开 API。更完整的数据边界和证据见 [抖音数据与边界说明](../docs/douyin-video-data-052.md)。

## 桥契约

MethodChannel `openscope/bili_detail/v1`，StandardMessageCodec；`bootstrap` 返回 `schemaVersion=1`、公开 entry、主题 ARGB、dark 和 tablet。

| 方法 | 输入/输出约定 |
| --- | --- |
| `select` | `selection` 整数；取消旧取数、清空播放器 |
| `detail` | `id,selection` → 详情、空值可选统计与本地收藏标志 |
| `related` | `bvid` → 相关推荐列表 |
| `comments` | `aid,page` → `items,page,hasMore`；`replies` 是真实子回复数量 |
| `play` | `bvid,cid,part,selection` → 清晰度标识/时长；媒体 URL 不传给 Flutter |
| `library` | `action=favorite/later` → 本地标志；无平台写操作 |
| `share` | 用户点击后系统分享公开标题/视频 URL |
| `official` | `login` → 官方子页面；保持详情引擎/滚动/播放位置 |
| `fullscreen` | `enabled` → 横屏沉浸播放/恢复方向和系统栏 |
| `close` | 结束详情 Activity，回到原列表 |

Android→Dart：`playbackState` 含 `selection,state`（错误只含稳定说明/代码）；`fullscreenChanged`；`officialVerified`。按选择序号和播放请求序号忽略过期结果。平台视图 `openscope/bili_player` 为原生 TextureView PlayerView。

后续整体迁移外壳时可将现有受限 MethodChannel 升级为 Pigeon 与能力清单；不要把 Flutter `dart:io` 网络直接替代现有认证/签名服务，不把搜索摘要伪装为完整内容。

## 构建与检查

已验证 Flutter 3.29.3 / Dart 3.7.2、JDK 17、SDK 35、NDK 27.0.12077973、CMake 3.22.1。宿主运行：

```powershell
Set-Location D:\OpenScope
.\scripts\build-local.ps1 -Target Verify
```

模块检查（设置 `PUB_CACHE` 为当前机器缓存目录）：

```powershell
Set-Location D:\OpenScope\flutter_detail
flutter analyze --no-pub
flutter test --no-pub
```

0.5.3 已通过 33 项 Flutter 测试、106 项宿主 JVM 测试、analyze 和 Verify。`test/tablet_test.dart` 的 5 项测试覆盖宽屏/窄屏、1067×1600 竖屏、1.3 倍文字、评论懒加载、推荐返回、正文滚动和图集页码保持。小红书脚本 fixture 可在工程根目录运行 `node scripts/check-xhs-note-detail.cjs`，共 7 组（本次未修改该脚本）。开发用 `ReadingDetailProbe`（只在 androidTest 包）可带 `platform=ZHIHU/XHS`、可选 `url`、`sample`、`open=ZHIHU/XHS` 和 `holdMs` 参数；它不负责完成登录或验证码。详细线上与离线证据必须分别查看版本说明，不能仅以测试通过宣称账号端到端可用。

不编辑生成的 `.android` / `.ios`；构建脚本调用 `flutter pub get` 生成接入 glue。不执行 clean 或递归删除。`pubspec.lock` 随模块保留。不要改动只读参考项目 `D:\Projects\LiteTale`。

开发用 `BiliPlayerGestureProbe` 会打开一条公开 B 站视频，经 Flutter 平台视图实际注入触摸事件，检查单击/双击、左右滑动、纵向滑动、显式播放按钮，以及横屏中的同一组操作。它仅在 androidTest APK 中存在，不输出账号信息或媒体地址。运行前构建 `-Target Probe` 并安装 debug 与 androidTest 包，再使用 `adb shell am instrument -w dev.mediasearch.test/dev.mediasearch.BiliPlayerGestureProbe`；测试依赖官方接口可用。
