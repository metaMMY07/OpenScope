# OpenScope Android 0.5.2 本地验收

抖音普通视频在手机和平板均进入 Flutter Material You 详情与 Android Media3 播放器。长视频沿用 B 站的操作：单击显示进度与控制栏、双击暂停/播放、左右滑动预览目标时间并在松手时跳转；短视频单击暂停/播放、循环当前视频、上下滑动切换本次搜索中的真实视频。模式可手动切换。宽屏长视频采用播放器与详情双栏，短视频按原比例居中，不裁切成横屏。

Bilibili、小红书和知乎仍仅在手机（最小宽度 1–599dp）接管受支持详情，三者平板保留原官方 WebView。Compose 外壳、原有账号与本地内容库继续复用；没有整体改成 Flutter，也没有修改只读 LiteTale 项目。

## 功能和边界

- 展示匹配当前视频的标题、作者、简介、发布时间、时长以及实际取得的赞/评论/收藏/分享等统计。缺失统计不补零，详情响应中掩码为 0 的播放量不展示；标题和简介相同时只显示一份。
- 短视频观看队列来自本次查询，过滤为普通视频并保持顺序，最多 40 项；到达边界明确提示。没有伪造推荐流，不能把有限搜索结果称作无限推荐。
- 一个 Activity 持有一个 ExoPlayer，切换视频取消旧请求并忽略迟到事件。手动切换观看模式保留同一健康播放器；打开官方子页面时暂停，返回保留播放器并重新取详情。支持本地收藏/稍后看及系统分享；评论与账号互动由官方页面完成。
- 全屏进入沉浸横屏，隐藏应用与系统栏。没有常驻“退出全屏”或刷新浮层；系统返回先退出全屏，自动隐藏的播放器控制栏仍能操作。
- 详情从本机官方页面自行发起、与当前 ID 匹配的响应读取，必要时使用严格匹配的 DOM。临时取数 WebView 结束、失败或取消后销毁；搜索服务可能保留独立页面，不能宣称整个进程完全没有网页开销。90 秒、最多 6 项的详情缓存仅在内存中。
- 签名媒体 URL 与会话留在 Kotlin，不传入 Flutter DTO，也不保存到本地内容库。只允许 HTTPS 官方媒体 CDN 并复查重定向。播放量使用现有 SQLite 独立 `views` 列；修正了开发过程中把它误塞入互动计数白名单导致加载失败的问题。
- 图集、Blob、已知 DRM、没有可用媒体地址、登录/挑战/限流与解析失败保留官方回退。付费/直播、所有编码与画质、字幕和弹幕覆盖并未实现。抖音仍是实验来源。

## 验证范围

2026-10-05，API 35 x86_64 模拟器。播放器手势矩阵使用 Debug 开发探针；最终 minified Release 另做覆盖安装与实际 UI 检查，不能将 Debug 矩阵称作四组 Release/真机验收。

| 检查 | 实际结果 |
| --- | --- |
| Flutter | analyze 无问题；28 项测试通过，含窄屏布局、缺失统计、播放状态、迟到事件、队列边界、模式切换及官方返回控制流 |
| Android JVM | 22 个 suite，106 项，0 失败/错误/跳过；含手机/平板路由、URL、解析、播放量与旧库格式往返 |
| JavaScript | 抖音提取 20 组、响应观察 10 组、小红书回归 7 组 fixture 通过；仅证明可控输入中的分支 |
| 完整构建 | Verify 成功，4m7s，197 个 Gradle 任务；Debug、单测、lint、双 ABI Release |
| Lint | 0 错误、44 警告；并非零警告 |
| Release 安装/启动 | x86_64 包覆盖安装成功，旧收藏、历史与设置保留；从内容库普通抖音视频进入 `DouyinVideoActivity`，已查看真实画面与 Material You 页面 |
| Release 操作与返回 | 实际点击收藏/稍后看、从短视频切换详情模式、打开 `DouyinOfficialActivity` 并系统返回；收藏标志、滚动位置和显示的播放进度保留（无障碍节点及边界复核），未执行平台写操作 |
| B 站手势回归 | 本次 Debug 实际触摸检查通过竖屏与横屏单击控制、双击暂停/播放及水平寻进度；B 站完整历史验收见 0.5.0 |
| 视觉复核 | 手机深色、平板浅色长短视频与横屏全屏已亲自查看；平板短视频补连续播放截图，确认普通模式也有实际画面 |

四种抖音配置的最终完整探针均 `complete=true`，内容为两条普通公开视频：

| 配置 | 视频 | 原生播放器首帧 | 播放器时长 |
| --- | --- | ---: | ---: |
| 手机 411dp、深色 | 短 `7692362378063272891` | 25,225ms | 71,402ms |
| 手机 411dp、深色 | 长 `7680556202438282546` | 25,685ms | 2,035,350ms |
| 平板 1067dp、浅色 | 短（同上） | 24,183ms | 71,402ms |
| 平板 1067dp、浅色 | 长（同上） | 27,511ms | 2,035,350ms |

长视频检查实际单击控制、双击暂停/播放；短视频检查实际单击暂停/播放、到尾循环以及切到真实下一条 `7690465308934491418`、再返回缓存的前一条。两种模式均检查左右滑动、暂停状态保持、沉浸横屏与系统返回。探针通过 Android 无障碍全局 Back 测试真实系统返回；早期合成 `KEYCODE_BACK` 没有进入 API 35 返回调度，早期失败记录保留，未当作通过结果。竖视频全屏检查 Activity 方向，未错误要求视频自身宽大于高。

上述首帧从启动详情 Activity 起计，使用 Media3 `onRenderedFirstFrame`，包含本机官方取数、引擎与播放加载；它不是搜索时延，也不表示整页已完成绘制。短视频初始/刚切换的两秒截图曾出现黑画面，延后连续播放和最终 Release 画面已复查；未凭单张截图推断持续黑屏，也未把原生首帧事件当成视觉稳定或 FPS 证明。

单次模拟器覆盖安装墙钟 2.601 秒；强停后主界面 `am start -W` 的 COLD TotalTime 为 2072ms。ARM64 真机尚未安装实测。没有达到原始冷启动 <0.5 秒、热搜索 <1 秒的验收，首次抖音取数仍约 24–28 秒；目标真机帧耗时、掉帧、内存、耗电及蜂窝风控未测。

## 真实截图

手机短视频为最终 Release 截图，平板和长视频为最终手势探针/连续播放截图，均来自实际页面与原生播放，未用 fixture 伪装线上结果。

| 手机短视频 | 手机长视频 |
| --- | --- |
| ![Release 手机短视频](images/openscope-052-douyin-short-phone.png) | ![手机长视频](images/openscope-052-douyin-long-phone.png) |

| 平板短视频 | 平板长视频 |
| --- | --- |
| ![平板短视频连续画面](images/openscope-052-douyin-short-pad.png) | ![平板长视频双栏](images/openscope-052-douyin-long-pad.png) |

![短视频沉浸横屏，按比例显示](images/openscope-052-douyin-short-fullscreen.png)

## 安装包

包名 `dev.mediasearch`，versionName `0.5.2` / versionCode `21`，Android 10+（minSdk 29、targetSdk 35）。两个包均通过 `apksigner verify`，沿用内部测试签名，可覆盖同签名旧版。仅本地构建，没有提交、推送或上传 GitHub Release。

| APK | 字节数 | SHA-256 |
| --- | ---: | --- |
| `artifacts/OpenScope-0.5.2-arm64-v8a.apk`（手机和平板，约 29.85 MB） | 29848267 | `0f232a8be7868b3a7955009dd3e95fbb04eb9042ede7e5639febab0f64378a99` |
| `artifacts/OpenScope-0.5.2-x86_64.apk`（模拟器，约 31.76 MB） | 31759999 | `48e31dfdb0e156608b18c9aa98a762ff00d91d1bb5c840961389f50d00b9301f` |

证书 SHA-256：`583079a20081a1bedaf8c1fbdf93e92bf3cc3544e0f7246fef7b1625d9066a02`。

## 证据与下一步

本地原始记录：`artifacts/douyin-052-verification.json`、`douyin-052-verify.log`、`douyin-052-flutter-final-analyze.log`、`douyin-052-flutter-final-tests.log`、`douyin-052-extractor-check.log`、`douyin-052-response-check.log`、`douyin-052-xhs-regression-check.log`；实播矩阵在 `douyin-052-short-accepted-live.log`、`douyin-052-long-final-live.log`、`douyin-052-short-pad-live.log`、`douyin-052-long-pad-live.log`，连续画面复查在 `douyin-052-short-pad-visual.log`。早期失败记录保留供复核，不能仅凭命令 exit=0 宣称探针成功。

下一步优先检查目标手机/平板连续切换、拖进度、模式切换和官方返回的可见首帧与帧耗时；在蜂窝/Wi-Fi 下测会话失效、挑战与 CDN 超时，验证码由用户在官方页完成。补不同编码、横竖比例、超长视频、不支持的图集/直播与账号受限内容。小红书已登录真实图文提取/保存仍需补测，不能被本次抖音结果覆盖。

入口、桥和后续计划见 [模块 README](../flutter_detail/README.md)、[抖音数据契约](douyin-video-data-052.md)、[提取边界](douyin-extraction-assumptions-052.md) 与 [6.1sol 交接](flutter-native-pages-handoff-6.1sol.md)。构建仍用 `scripts/build-local.ps1 -Target Verify`；不执行 clean、批量/递归删除或修改只读参考项目。
