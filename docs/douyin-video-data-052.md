# 抖音原生视频页：取数与桥

工作目录 `D:\OpenScope`。0.5.2 / code 21 已完成本地构建及模拟器长、短视频手势验收；范围、实测耗时与包信息见 [0.5.2 验收](release-0.5.2.md)。本文件描述数据契约，不能将其外推成所有设备与内容已经验收。

范围按用户最新要求：抖音普通 `/video/{id}` 同时接管手机和平板。Bilibili、小红书、知乎仍仅接管最小设备宽度 1–599dp 的既有受支持详情，平板继续官方 WebView。账号登录、验证、评论及远端互动保留官方子页面。

## 展示与取数

`DouyinVideoActivity` 持有一个 Media3 播放器；Flutter `/douyin` 负责 Material 3 页面。本次搜索中的真实抖音条目构成最多 40 条的观看队列，不伪造推荐或无限信息流。长视频默认单击显示控制、双击暂停/播放、水平滑动调整进度；短视频默认单击暂停/播放、上下切换本次结果、循环当前视频，同样可水平调整进度。观看模式可手动切换，默认按实际时长/比例选择，不能将此规则当作抖音官方内容分类。

`DouyinDetailClient` 串行建立按需官方 WebView，使用本机 CookieManager 会话。只读取当前视频 ID 匹配的数据；结束、失败或取消时销毁取数页面。详情进程内缓存 90 秒、最多 6 项，媒体地址不写入本地内容库。页面与媒体加载仍受网络和平台影响，Flutter 自行布局不等于签名接口稳定或首屏小于 1 秒。

文档开始脚本 `douyin-detail-response.js` 观察页面自己发起的详情 GET 成功响应，精确允许已观察的 `https://www.douyin.com` 与 `https://www-hj.douyin.com` 的 `/aweme/v1/web/aweme/detail/`；当前页面须为 `www.douyin.com/video/{id}`。响应最多 1 MiB，只投影匹配 ID 的公开字段，不额外请求接口、不复制原始响应或认证树。提取器优先读取这一只读单条快照，再使用已知页面存储或严格校验后的 DOM 回退。

Kotlin `DouyinVideoParser` 再次校验 ID、HTTPS、CDN 域、类型、数字和缺失值。图集、Blob、已知 DRM 或无直接媒体地址保留官方页入口。计数缺失时不补零；DOM 中“万/亿”显示值标为近似。播放量按现有库的独立 `SearchItem.views` 列存储，在公开 DTO 的 stats 中合并，不写入 `metricCounts` 白名单；详情响应掩码为 0 的播放量不展示。只支持当前已取得的可播放来源，不能宣称付费、DRM、直播、所有编码/画质都支持。

## MethodChannel

`openscope/douyin_detail/v1` / `schemaVersion=1`；原生播放器平台视图为 `openscope/douyin_player`。

| 方法 | 契约 |
| --- | --- |
| `bootstrap` | 当前公开 entry、观看 queue、宿主主题 ARGB、dark |
| `select` | `id`、递增 `selection`，取消旧请求并清旧媒体 |
| `detail` | 同一 `id` / `selection`，可 `refresh=true`；返回标题/介绍、作者、时间、可空统计、媒体尺寸/时长、观看默认、notice、本地标志 |
| `play` | 同一 `id` / `selection`、`shortMode`；返回可空 durationMs 和播放器当前 state；健康同一视频只切模式，保持进度 |
| `library` | `favorite` / `later` 为 OpenScope 本地操作 |
| `share` | 系统分享标题及官方内容 URL |
| `official` | 官方子页面；返回后重新读取详情，保留当前播放器与进度 |
| `fullscreen` | 沉浸横屏；系统返回先退出全屏 |
| `close` | 释放当前详情 Activity，返回原列表 |

事件为 `playbackState(selection,state)`、`verticalSwipe(selection,direction)`、`controlsVisibility(selection,visible)`、`fullscreenChanged`、`officialVerified` / `officialReturned`。旧 selection 的事件不能覆盖新视频。短视频信息卡随原生底部控制栏显示而上移，控制栏收起后回到原位；全屏不放置常驻退出按钮，宿主系统返回回调先恢复原方向与系统栏。仅返回官方页不是已登录的证据。

媒体签名地址、Cookie、认证树留在 Kotlin / 官方页面；Dart 只有公开 DTO。Media3 CDN 请求只带 UA/Referer，不带账号 Cookie。初始与重定向后的地址均校验 HTTPS/CDN；不为未知地址放宽白名单。探针、日志和截图不得输出真实账号凭据或完整签名 URL。

## 开发检查

Node 脚本在控制样本中验证提取规则；Flutter widget 测试验证布局与桥控制流；JVM 测试验证路由、解析和失败分类。这些均不能替代真实原生视频首帧、进度滑动、队列切换、全屏/返回的触摸验收。`DouyinVideoProbe` 为仅开发的 instrumentation，依赖官方页面和当前账号会话。

构建使用 `scripts/build-local.ps1 -Target Probe` / `Verify`。禁止执行 clean 或批量/递归删除。LiteTale 只读。
