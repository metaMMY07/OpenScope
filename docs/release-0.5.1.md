# OpenScope Android 0.5.1 本地验收

本版为小红书和知乎新增手机 Flutter 阅读页，采用与 Bilibili 相同的 Material 3 / Material You、宿主主题色、中性黑/白正文和默认图标。保留必要阅读功能：取得的正文、作者/时间/实际统计、图片查看与相册保存、字号、本地收藏/稍后看、系统分享。小红书图文支持轮播，知乎支持按正文顺序混排图片；评论、点赞/关注/平台收藏等账号操作、复杂内容和小红书视频使用官方子页面。

从搜索或内容库打开受支持的官方链接，设备最小宽度 1–599dp 时进入新阅读器；平板继续使用原官方 WebView。Bilibili 视频页及单击显示控制、双击暂停/播放、水平滑动调整进度的实现维持 [0.5.0](release-0.5.0.md)。应用外壳仍为 Compose，没有整体迁移 Flutter，也没有改动 LiteTale。

## 阅读与交互

- 正文惰性渲染，默认 18sp、行距 1.65，横屏限制内容列最大 760dp；段落可选择复制。图片按显示尺寸限制解码，阅读器缓存上限 32MiB。
- 图片查看可左右翻页、双指缩放和双击缩放；双击缩放采用 200ms 曲线过渡，手动操作会停止过渡。保存当前图片以 Android MediaStore 实际完成为准。
- 打开图片或官方子页面再返回，保留阅读滚动与图集位置；刷新时保留已有内容。失效、挑战、超时或不支持内容提供可见说明与恢复入口。
- Kotlin 负责会话、取数、缓存及原有 SQLite；Flutter 接收公开内容 DTO。详情内存缓存最多 6 项、120 秒，不是离线全文存档。缺失统计不补零，搜索摘要不当作完整正文。
- 小红书详情通过按需创建的官方 WebView 取得匹配笔记，完成/失败后销毁这一详情 WebView；搜索服务可能保留独立分页页面，不能声称整个进程没有后台网页开销。知乎复用现有签名接口，jsoup 解析 HTML 为不会执行网页脚本的内容块。

## 验证结果与实测范围

2026-10-04，API 35 x86_64 模拟器，最终 minified Release 0.5.1：

| 检查 | 结果与范围 |
| --- | --- |
| Flutter | analyze 无问题，10 项测试通过；含 320/412dp、放大字号、长文滚动/官方返回、登录错误、图集页码、缩放及保存当前图 |
| Android JVM | 21 个 suite，97 项测试，0 失败/错误/跳过 |
| 小红书 JS | 7 组 fixture 通过；只证明可控样本中的结构/匹配/回退 |
| 完整构建 | Verify 成功，4m25s、197 个 Gradle 任务；debug、单测、lint、双 ABI Release |
| Lint | 0 错误、41 警告；未将有警告描述为全部无问题 |
| Release 安装 | 模拟器覆盖安装成功，版本 0.5.1 / code 20，旧本地库/设置与知乎会话仍可使用 |
| 知乎真实内容 | 两条答案已读通：3 块/58 字符，以及 17 块/238 字符/5 张配图；标题/作者/时间、实际赞同和评论数显示成功 |
| 图片与返回 | Release 实际双击缩放；知乎配图写入 Pictures/OpenScope，最终 JPEG 68,598 字节、1262×443、MediaStore pending=false，读取后校验图片可解码；返回图片/官方页后正文区域像素一致 |
| 主题/横屏/平板 | 深浅色与手机横屏已查看；800dp 平板仍在 MainActivity 打开官方网页，测试后恢复原手机尺寸/旋转设置 |
| 小红书真实内容 | 当前模拟器会话失效，探针返回 LOGIN_REQUIRED；已登录笔记提取、真实图集与保存尚未完成验收 |

性能仅为一次模拟器观察值：流式覆盖安装 2.487 秒；主界面强停后的 `am start -W` TotalTime 2206ms，未达到原始冷启动 <0.5 秒目标。两次知乎探针的“搜索 + 详情”合计 4136ms / 3111ms，不能标成热开页、首帧或热搜索 <1 秒。目标真机帧耗时、掉帧、内存与耗电尚未测量；当前措施和测试不等于已经证明 60/120 FPS。

以下为最终 Release 的真实知乎截图；小红书没有用 fixture 冒充已登录页面截图。

| 手机深色 | 手机浅色 |
| --- | --- |
| ![知乎深色阅读](images/openscope-051-zhihu-dark.png) | ![知乎浅色阅读](images/openscope-051-zhihu-light.png) |

| 官方页返回前的位置 | 返回后的位置 |
| --- | --- |
| ![打开官方页前](images/openscope-051-before-official.png) | ![返回后保留位置](images/openscope-051-after-official.png) |

| 图片缩放 | 手机横屏 |
| --- | --- |
| ![真实配图双击缩放](images/openscope-051-image-zoom.png) | ![横屏内容宽度](images/openscope-051-landscape.png) |

证据在本地 `artifacts/reader-051-verification.json`、`reader-051-verify.log`、`reader-051-flutter-tests.log`、`reader-051-xhs-js-check.log`、`reader-051-zhihu-live.log`、`reader-051-zhihu-long-live.log`、`reader-051-xhs-live.log` 与 `reader-051-pad-route.log`。JVM 原始 XML 在 `app/build/test-results/testDebugUnitTest/`。

## 安装包

包名 `dev.mediasearch`，versionName `0.5.1` / versionCode `20`，Android 10+。两个包均通过 `apksigner verify`，沿用之前的内部测试签名，可覆盖同签名的旧版；此版仅在本地构建，没有提交、推送或上传 GitHub Release。

| APK | 字节数 | SHA-256 |
| --- | ---: | --- |
| `artifacts/OpenScope-0.5.1-arm64-v8a.apk`（手机，约 29.69 MB） | 29689890 | `96276f89d4caa900dac1c075671284c30689deb9a9dba998f4cb95b30512937a` |
| `artifacts/OpenScope-0.5.1-x86_64.apk`（模拟器，约 31.54 MB） | 31536086 | `704182c3bc70ff92acaf999097d3bf4e18534ad8da7799163923f253133070bd` |

签名证书 SHA-256：`583079a20081a1bedaf8c1fbdf93e92bf3cc3544e0f7246fef7b1625d9066a02`。Flutter/Media3 增量沿用 0.5.0，体积不再是 0.4.14 的约 10.8 MB。

## 下一步验收与交接

1. 小红书用已有账号在 App 内官方页重新登录；验证多图、长文、视频三种笔记的内容 ID、正文、图片顺序、实际统计、保存文件与返回页码。验证码由用户在官方页面完成。
2. 知乎补线上专栏文章、受限/付费/截断正文及复杂公式/表格/视频样本；不能把这两条回答样本外推到全部类型。
3. 目标手机检查图片连续翻页、长文快速滚动、字号切换、返回恢复、重复保存失败提示；记录帧耗时/掉帧和内存，并在蜂窝与 Wi-Fi 下测会话恢复、挑战/限流及耗时。保留当前官方回退。

代码入口、桥与构建命令见 [Flutter 模块 README](../flutter_detail/README.md)、[知乎数据交接](zhihu-reading-data-051.md)、[小红书数据交接](xhs-note-reading-data-051.md) 和 [6.1sol 交接](flutter-native-pages-handoff-6.1sol.md)。使用 Flutter 3.29.3 / Dart 3.7.2、JDK 17、SDK 35、NDK 27.0.12077973；`scripts/build-local.ps1 -Target Verify`。新增 jsoup 1.21.2 MIT 许可已纳入 App“来源与许可”。不要执行 clean、批量/递归删除或修改只读参考项目。
