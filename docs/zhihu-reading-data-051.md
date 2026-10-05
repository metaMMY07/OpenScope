# 知乎详情读取数据交接

知乎答案与专栏文章详情客户端已新增。客户端先用 `ReadingPolicy.reference` 检查 HTTPS 知乎链接，并要求 `SearchItem.id` 与链接类型及编号完全一致；成功后保留原始 `item.id`，请求只读取详情接口的正文，不把搜索摘要当正文，也不补造计数。

答案请求使用 `/api/v4/answers/{id}`，并 URL 编码 `include` 参数以请求 `content`、时间、问题标题、作者和可用的赞同/评论/收藏数；文章请求使用 `/api/v4/articles/{id}`。响应中的 `id` 必须与请求编号一致。正文由本地 jsoup 解析为段落、标题、引用、代码、链接、图片或 `unsupported` 块；脚本和样式不会执行。图片必须通过 `ReadingPolicy.image(ZHIHU)`。表格、嵌入媒体和公式保留说明块及 notice。大段文本拆分成不超过约 1,800 字符的块。详情计数只映射实际返回的 `voteup_count`、`comment_count` 和 `favorite_count`；缺失字段不会沿用搜索计数或补零。

空正文和明确无读取权限按 `UNSUPPORTED` 回退；适配器产生的登录、挑战、限流、网络和签名错误原样保留。详情显式 `is_paid`、`is_premium`、`is_truncated`、`truncated`、`content_truncated`、`is_limited`、`has_more_content` 或 `is_content_hidden`，或正文带付费/截断标记时，会设置 `limited` 并附 notice。没有正文但明确标记受限时返回受限占位块。

字段依据：答案/文章对象顶层包含数字或字符串 `id` 和 HTML 字符串 `content`；答案经 URL 编码的 `include` 请求正文、时间、问题标题、作者等字段。作者读取 `name`、`headline`/`description`、`avatar_url`，发布时间按 Unix 秒读取 `created_time`、`created` 或 `published_time`。

2026-10-04 在 API 35 x86_64 模拟器、当前本机会话下已读通两条真实回答：`2085189480554689460` 返回 3 块/58 字符、赞同 144/评论 35；`2086421048669501205` 返回 17 块/238 字符/5 张图片、赞同 8/评论 12。后一条的作者、标题、发布时间、正文与配图在最终 0.5.1 Release 中实际展示，图片缩放、相册保存、官方页返回及阅读位置也已复查。日志分别为 `artifacts/reader-051-zhihu-live.log` 与 `artifacts/reader-051-zhihu-long-live.log`；截图和保存证据见 [0.5.1 记录](release-0.5.1.md)。这些回答样本验证了当前答案的 `include`、正文/作者/时间和两种实际计数字段，不代表所有回答或文章都可读。

未验证项：专栏文章线上读取、实际收藏数、付费/截断字段的线上变体、复杂表格/公式/视频内容、目标真机的长文帧耗时仍只覆盖部分伪响应或待实测。不要把这些字段假设当作真实账号下已通过的能力。
