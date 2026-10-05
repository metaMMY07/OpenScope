# OpenScope Android 0.5.0 本地验收

本版先接管 Bilibili 的手机视频详情：顶部原生 Media3 播放器，Flutter Material 3 / Material You 简介与评论标签、作者、可展开标题/正文、真实统计、选集和左侧封面的相关推荐。设备最小宽度小于 600dp 的普通视频从搜索/内容库进入新页面；平板仍使用原来的官方 WebView，其他平台保持原路线。

画面单击显示底部进度条和控制栏，双击暂停或播放。左右滑动时显示目标时间和调整量，松手才跳转，保持原先播放/暂停状态。一屏最多调整 120 秒，短视频按全长映射；可反复滑动或拖动进度条定位。纵向滑动、取消事件、多指触摸和切换视频不会提交跳转。底部播放按钮、设置和进度条保留直接操作，横屏复用同一套手势；按钮命中采用播放器内部坐标，避免 Flutter 嵌入视图旋转后的屏幕坐标偏差。

本地收藏/稍后看使用原 SQLite。关注、点赞、投币、B 站收藏、发送弹幕和楼中楼使用官方子页面；关闭子页面后恢复当前视频。打开推荐视频再返回时，使用当前浏览会话的推荐快照，保留同一批条目、选集、展开状态和滚动位置；不重新请求推荐导致顺序变化。普通 MP4 失败时保留官方播放入口。

## 检查记录

- Flutter analyze 无问题，4 项 widget/模型测试通过，覆盖 320/412dp、1.3 倍字号、空字段/中性白深色文字、图片来源、推荐返回的内容与位置。
- Android JVM 76 项单测、0 失败/错误，含 10 项详情客户端、3 项设备/URL 路由、5 项进度边界和分段媒体换算；其余为原有测试。
- `BiliPlayerGestureProbe` 在 debug 包中，经真实 Flutter 平台视图和 Media3 注入触摸事件，竖屏/横屏全部通过：单击显示控制而不暂停、双击暂停/恢复一次、左右滑动、纵向滑动不跳转、显式播放按钮和保持播放状态。暂停时从 60000ms 右滑到 102000ms，再左滑回 60000ms；两种方向均保持暂停。报告：`artifacts/bili-player-gesture-probe.txt`，`complete=true` / `INSTRUMENTATION_CODE=-1`。
- minified x86_64 Release 真实播放、头像/封面/统计、评论、横屏沉浸播放和双击/进度滑动已复查。打开推荐的“当你把13mini升级到ios27后”，系统返回后，同一批推荐保留在同一位置；对照截图记录在下方。
- 最终 `scripts/build-local.ps1 -Target Verify` 成功（5m 12s，197 个 Gradle 任务），包含 debug、JVM 单测、lint 和双 ABI Release。Lint 为 0 错误 / 40 警告；其中包含 Media3 私有字符串资源告警，按钮已有内容描述。完整构建输出位于 `artifacts/flutter-bili-verify.log`。
- 最终 Release 在同一进程中完成 800dp 平板 → 411dp 手机 → 800dp 平板的入口检查：平板留在 MainActivity 的官方 WebView，手机进入 BilibiliPhoneActivity。卡片回调通过共享的最新宽度状态判断，避免重组后仍使用旧尺寸。活动记录位于 `artifacts/bili-route-regression.txt`。测试后恢复手机窗口和原深色偏好。
- 手机详情的浅色与深色模式均已查看，正文和默认图标保持中性黑/白，强调色与主界面一致。以下是实际模拟器截图；不代表真机帧率或耗电验收。

| 手机深色 | 手机浅色 |
| --- | --- |
| ![手机深色详情](images/openscope-050-bili-dark.png) | ![手机浅色详情](images/openscope-050-bili-light.png) |

| 评论 | 横屏暂停与跳转后的控制栏 |
| --- | --- |
| ![真实评论](images/openscope-050-bili-comments.png) | ![横屏控制栏](images/openscope-050-bili-fullscreen-controls.png) |

| 打开推荐前 | 从推荐返回后 |
| --- | --- |
| ![打开推荐前的位置](images/openscope-050-bili-related-before.png) | ![返回保持内容与位置](images/openscope-050-bili-related-back.png) |

## 真实数据与性能范围

2026-10-04，API 35 x86_64 模拟器的 App Cronet 对 `BV1xx411c7mD` 顺序读取成功：详情 1490ms、推荐 192ms、评论 173ms、播放信息 121ms，均 HTTP 200 / code 0。推荐 40 条，匿名评论只返回 3 条，不能当作完整评论列表。播放为 quality 64 的普通 MP4。详情、封面、头像、真实统计、评论及真实视频帧已显示；这是一次样本，不能外推用户手机和所有视频。详细证据见 [接口记录](bili-detail-data-evidence.md)。

0.5.0 最终 x86_64 Release 在模拟器流式覆盖安装成功，用时 2.500 秒。本轮手机窗口的主界面冷启动样本 `am start -W` TotalTime 为 2268ms；最终包的平板窗口另一次冷启动为 1894ms。均不满足原始 <0.5 秒冷启动目标。此次未测真机帧率/耗电、首帧或热搜索 <1 秒；主界面搜索链路也没有因详情页接入而改变。APK 因 Flutter/Media3 增大，体积不再是旧版约 10.8 MB。

## 包与边界

包名 `dev.mediasearch`，versionName `0.5.0` / versionCode `19`；Android 10+，沿用内部测试签名，可覆盖同签名的 0.4.14/code18。此版只在本地构建，未推送或上传 GitHub Release。两个最终包均通过 `apksigner verify`，证书 SHA-256 为 `583079a20081a1bedaf8c1fbdf93e92bf3cc3544e0f7246fef7b1625d9066a02`。

| APK | 字节数 | SHA-256 |
| --- | ---: | --- |
| `artifacts/OpenScope-0.5.0-arm64-v8a.apk`（手机，约 29.2 MB） | 29226156 | `be2370698a6a06a94ab78c5f97536a6196afd68571daf7e147549b0d350aa8a3` |
| `artifacts/OpenScope-0.5.0-x86_64.apk`（模拟器，约 31.1 MB） | 31072352 | `75208a152189cf683b725962bffd5843ba2581c29ec9d15df2be7b37c94055ae` |

尚未实现：DASH、会员/付费或 DRM、原生清晰度切换、弹幕覆盖、字幕、直接账号写操作、原生 UP 主主页；遇到这些能力仍使用官方页。多分段的进度换算有单测，真实多分段/多 P 视频、登录后不同清晰度、用户真机视频解码与手势延迟仍需目标设备复测。

工程与后续交接：[模块 README](../flutter_detail/README.md)、[四平台方案与 6.1sol 交接](flutter-native-pages-handoff-6.1sol.md)。使用 Flutter 3.29.3 / Dart 3.7.2、SDK 35、JDK 17、NDK 27.0.12077973；`scripts/build-local.ps1 -Target Verify`。不编辑生成模块目录，不执行 clean 或批量删除，LiteTale 仅作只读参考。
