# 小红书笔记详情提取交接

`browser/xhs-note-detail.js` 只在官方 `www.xiaohongshu.com` / `xiaohongshu.com` 的 `/explore/{24位ID}`、`/search_result/{24位ID}` 或 `/discovery/item/{24位ID}` 路径读取当前笔记。它先按 URL ID 查 `window.__INITIAL_STATE__.note.noteDetailMap[ID]`，最多解开四层 Vue `value` 包装，并要求笔记对象自己的 `noteId`、`note_id` 或 `id` 与 URL 一致；存在 `currentNoteId` 时也要求匹配。脚本不会返回 store、cookie、session、token 或视频地址。

预期状态结构是 `note.noteDetailMap[ID]` 含 `note`（也兼容 `noteInfo` 或直接笔记对象），正文字段为 `title` / `desc`（或 `description`），作者为 `user` / `userInfo`，统计为 `interactInfo`，图集为 `imageList`。图像按原数组顺序取每张的 `infoList` 中 `WB_DFT`、再 `WB_PRV`，最后回退 `urlDefault` / `url`；输出和 Kotlin parser 只接受 HTTPS `*.xhscdn.com`。发布时间的毫秒值转换为秒，`万` / `亿` / `k` / `m` 统计值转为数值，未知值省略。Parser 按真实换行生成有序 paragraph blocks，长文本按最多 1800 UTF-16 字符分块并保留全文；用于本地记录的 `SearchItem.summary` 是前 1000 字符预览。

store 没有正文时才读可见的 `#detail-title` 与 `#detail-desc` / `.note-content`；DOM 图片只从两者共同详情祖先下 `.note-slider`、`.note-detail-slider` 或 `[data-note-detail-slider]` 范围内的轮播 slide 查询，不遍历全站图片。纯图笔记可凭匹配的 store 与真实图集完成，parser 留空 blocks，并在无原题时使用“图文笔记”显示标签。视频仅提供封面、介绍和官方页面播放提示；不提取或声称接通视频播放地址。挑战和登录由 `challenge` / `loginVisible` 返回，并由 Kotlin parser 转成可观察的 typed failure。

0.5.1 的 `XhsDetailClient` 使用带本机 CookieManager 会话的临时官方 WebView，保留笔记原 URL 的验证参数，串行提取；完成、失败或取消后销毁这一个详情 WebView。不能把搜索服务自身的分页 WebView 也描述为已经销毁。

验证证据：`scripts/check-xhs-note-detail.cjs` 的 7 组 JS fixture 已通过，覆盖 Vue 包装、当前 ID 匹配、图集顺序/场景优先级、CDN 域名、真实计数/时间、视频回退及登录/挑战；8 项 Kotlin parser 测试随 97 项宿主 JVM 测试通过。Flutter 的窄屏图集、返回后页码、双击缩放和保存当前图测试也通过。

2026-10-04 API 35 模拟器真实探针返回 `LOGIN_REQUIRED`，当前小红书会话已失效；日志为 `artifacts/reader-051-xhs-live.log`。因此尚未用已登录实时状态快照或设备笔记验证字段/CSS selector，也没有小红书真实图片保存成功的结论。下一步由已有账号在 App 内官方页重新登录，选择一条多图、一条长文及一条视频笔记，对照原页逐项验证正文、图片顺序、时间/计数、保存文件、返回页码与验证码恢复。页面结构如有变化，以观察到的官方页面为准修选择器；不能用搜索卡片摘要补正文。
