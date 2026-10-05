# Bilibili detail client evidence

Live probes ran on 2026-10-04 against `https://api.bilibili.com` with JSON `Accept`, the ordinary Bilibili `Referer`, and a browser user agent. No `Cookie` header or cookie value was supplied.

## Successful official responses

- `GET /x/web-interface/archive/related?bvid=BV1xx411c7mD` returned HTTP 200 and `code: 0` with 40 items. The first item included `bvid`, `aid`, `title`, `pic`, numeric `duration`, `cid`, `owner`, and `stat`; its values included bvid `BV1AGLZzsE52`, aid `114405933062622`, cid `29630595568`, and duration `4061` seconds. Its owner and statistics are nested objects, so the parser reads `owner.name` and `stat.view` / `stat.reply`.
- `GET /x/v2/reply?type=1&oid=114405933062622&pn=1&ps=20&sort=2` returned HTTP 200 and `code: 0`. `data.page` contained `num: 1`, `size: 20`, and `count: 45`; replies contained `rpid`, `member`, `content.message`, `like`, `ctime`, and `rcount`. The three returned rows had child counts `0, 1, 0`, confirming `replies` is represented as a numeric count in the Flutter-facing comment item.
- `GET /x/player/playurl?bvid=BV1AGLZzsE52&cid=29630595568&qn=64&fnval=0&fourk=0` returned HTTP 200, `code: 0`, `format: mp4720`, `quality: 64`, one `durl` segment, and `timelength: 4060842`. The segment contained `length`, `size`, `url`, and one `backup_url`; the primary URL path ended in `.mp4`. The signed media URL is intentionally omitted here.

## Failed official response and handling

- `GET /x/web-interface/view?bvid=BV1xx411c7mD` returned HTTP 412 Precondition Failed. A second detail request for the first related bvid also returned HTTP 412. The existing Bilibili adapter classifies HTTP 412 as rate limited, so this client uses `FailureKind.RATE_LIMITED` for that status and does not manufacture a detail object.
- The live probes confirm related, comments, and ordinary qn 64 playback response shapes. A successful detail response and multi-page detail data were not available from this network path. The corresponding detail parsing cases are represented by fake-transport tests, not claimed as live observations.
- A `fnval=0` response with no `durl` is classified as `UNSUPPORTED`; the client does not switch to DASH or another route. Media URL strings remain verbatim in the native result for the caller's CDN policy.

The implementation also maps the established business codes `-101` (login), `-352` (challenge), and `-412` (rate limit) to the existing `FailureKind` values. Other business errors are surfaced rather than converted to empty success results.

## Android App probe (2026-10-04)

The desktop Python observations above are a separate network path. In the Android API 35 emulator, the new developer-only `BiliDetailProbe` used the App's `CronetTransport` and existing on-device session service. It does not print Cookie values or signed media URLs. Probe output: `D:\OpenScope\artifacts\bili-detail-live-probe.txt`.

For `BV1xx411c7mD`, all four requests returned HTTP 200 / business code 0: view 1490ms, related 192ms, comments 173ms, playurl 121ms. These are one sequential emulator sample, not phone/search benchmarks. The detail contained aid 2 / cid 62131, title, author, publish time, real counters and one page. The related endpoint returned 40 items; this anonymous comment response supplied three rows, so it does not prove complete comment retrieval. Playback supplied one MP4 segment, quality 64, duration 2055157ms, on a `bilivideo.com` subdomain.

The minified 0.5.0 x86_64 Release was subsequently opened through a real Bilibili video already in the local library. Detail, author avatar, real counts, related thumbnails and comments were rendered in Flutter; frames played through native Media3. Phone full-screen playback and return were checked on the emulator. Final screenshots and packaging/functional limits are linked from `release-0.5.0.md`; this is not evidence for paid media, native account writes, or all four platforms.
