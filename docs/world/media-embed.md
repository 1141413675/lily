# 第三方媒体链接的播放可行性

验证日期：2026-12-10。验证方式：对每个平台**公开的嵌入播放地址**发 HTTP 请求，读状态码、`X-Frame-Options` 与 CSP 的 `frame-ancestors`；再用 `assets/world/media-probe.html` 独立测试页人工打开。全程不抓接口、不破解，只用平台自己公开的嵌入地址。

| 平台 | 公开嵌入地址 | 实测响应 | 能否 App 内播放 | 降级方案 |
|---|---|---|---|---|
| 哔哩哔哩 | `https://player.bilibili.com/player.html?bvid=BV...` | 200 `text/html`，标题「External Player - 哔哩哔哩嵌入式外链播放器」，无 `X-Frame-Options`、无 `frame-ancestors` | 可以嵌入。App 内出声与全屏：**未验证**（需真机） | 嵌入失败时用 `bilibili://video/<bvid>` 跳转 App，再不行用网页 |
| 网易云音乐 | `https://music.163.com/outchain/player?type=2&id=...` | 302 → `music.163.com/m/outchain/player` → 200 `text/html`，无 framing 限制头 | 可以嵌入。未登录能否播完整曲目：**未验证** | 只播 30 秒试听片段；不可用时跳转网易云 App |
| 腾讯视频 | `https://v.qq.com/iframe/player.html?vid=...` | 200 `text/html`，无 framing 限制头 | 地址可嵌入，需真实 `vid` | 复制链接到浏览器；或跳转腾讯视频 App |
| 抖音 | 官方不提供 iframe 播放器 | `www.douyin.com` 返回 `X-Frame-Options: DENY`，CSP `frame-ancestors` 白名单不含第三方站点 | **不可嵌入** | 只存链接与封面，播放时跳转抖音 App |
| QQ 音乐 | `https://y.qq.com/iframe/player.html?type=0&songid=...` | **404**，旧接口已下线 | **不可嵌入** | 跳转 QQ 音乐 App |

## 结论

1. 视频侧可用哔哩哔哩的官方外链播放器；音乐侧可用网易云音乐的外链播放器。这两家是唯一给出「明确对外嵌入用途」地址的平台。
2. 抖音与 QQ 音乐做不了内嵌，只能做「贴链接 → 显示封面 → 点开跳 App」。这两家的限制来自服务端响应头，不是客户端能绕的。
3. 腾讯视频的 iframe 地址能打开，但 `vid` 与剧集绑定，取 id 需要用户自己从网页地址里复制，不做自动解析。

## 降级顺序（阶段 7 按此实现）

1. 尝试内嵌播放（bilibili / 网易云）。
2. 内嵌失败 → 深链跳转对应 App。
3. 深链失败 → 用系统浏览器打开链接。
4. 全部失败 → 只保留封面与标题，标注「仅记录」。

## 未验证项

- App 内 WebView 实际播放（声音、全屏、后台续播）：需要真机，按规则先停下询问，未做。
- 各平台的登录态要求：未验证。
- 版权与防盗链的长期稳定性：只能随用随查，本表结论只代表 2026-12-10 的响应。

## 测试页

`app/src/main/assets/world/media-probe.html`，独立页面，不依赖 App 其它模块：

- 三个平台的真实 embed 已经写死在页面里，打开就能看能不能播。
- 顶部输入框可粘贴链接，按 5 条规则识别，能内嵌的直接出预览，只能跳转的给出原因。
- 本机浏览器直接打开即可：`open app/src/main/assets/world/media-probe.html`。