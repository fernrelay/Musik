# Third-party notices

## Backdrop / AndroidLiquidGlass

- Artifact: `io.github.kyant0:backdrop:1.0.0` (Android AAR, packaged in the APK).
- Upstream: <https://github.com/Kyant0/AndroidLiquidGlass>
- License: Apache License 2.0. The library supplies the real `drawBackdrop`, `vibrancy`, `blur` and `lens` RenderEffect implementation used on the home screen; this project does not reimplement those effects with static gradients.
- Compose runtime/foundation/UI 1.9.4 and Kotlin 2.2.21 are existing AndroidX/Kotlin dependencies under their respective Apache 2.0 licenses.

## rdev/liquid-glass-react (design reference)

- Reference: <https://github.com/rdev/liquid-glass-react>, MIT License.
- Only visual/design ideas were borrowed: the double specular edge, a static sheen highlight, chromatic edge dispersion (evaluated; disabled on A306 for performance), and elastic press scaling. No React/TypeScript source is shipped.

## 1.1.0 DeepSeek native client

The new `:deepseek-client` uses the existing pinned OkHttp 4.12.0, kotlinx-coroutines 1.9.0 and kotlinx-serialization-json 1.7.3 dependencies (Apache-2.0). The native HTTP/tool boundary was implemented in this repository against the official DeepSeek Chat Completions and Tool Calls documentation, checked 2026-10-22. No third-party agent runtime, server, CLI or JS engine was added. Provider API usage remains subject to the user's own DeepSeek account and service terms.

## QQ Music client

The root MIT grant excludes `qqmusic-client/` and code ported from the upstream projects below. V25 uses a Kotlin client. The implementation records identify both Android protocol references and requests ported from upstream code.

| Upstream | License declared at the cited revisions | Use in Musik |
| --- | --- | --- |
| [L-1124/QQMusicApi](https://github.com/L-1124/QQMusicApi) | [GPL-3.0-or-later](https://github.com/L-1124/QQMusicApi/blob/ba95861ee9391f5b5f60f89caa8d4de4af160c8b/pyproject.toml) | [Initial revision](https://github.com/L-1124/QQMusicApi/tree/ba95861ee9391f5b5f60f89caa8d4de4af160c8b) for Android login, session handling, search, playlists, and playback URLs. [Later revision](https://github.com/L-1124/QQMusicApi/tree/c046788dd1f11daacc74da487cbbf1bcd8ac6f33) for recommendations, song types, and playlist operations. |
| [Yyyangshenghao/simple-music](https://github.com/Yyyangshenghao/simple-music) | [GPL-3.0-only](https://github.com/Yyyangshenghao/simple-music/blob/353caf01c4ccf638c00c2caa4785a82ab3331b77/package.json) | [Playback and lyric requests](https://github.com/Yyyangshenghao/simple-music/blob/353caf01c4ccf638c00c2caa4785a82ab3331b77/server/lib/qq-client.ts), including quality-specific filenames, playback URLs, lyric decoding, and cover image addresses. A [later account-data route](https://github.com/Yyyangshenghao/simple-music/blob/d1adb95b75df1d6089c3f183ffb1aa350c908cad/server/routes/qq-account-data.ts#L70-L104) was consulted for playlist selection. |

The [V25 Kotlin contract definitions](qqmusic-client/src/main/kotlin/com/qingyin/qqmusic/QqFeatureContracts.kt) record the later references in the source. A copy of the [GNU GPL version 3](qqmusic-client/licenses/GPL-3.0.txt) is included for reference. The upstream terms continue to apply to material covered by those licenses, including any obligations applicable to distribution of a combined work.

AndroidX Media3, Room, RecyclerView, OkHttp and Kotlin libraries retain their upstream licenses.

The NetEase entries below are historical references from earlier builds.

## NeteaseCloudMusicApiEnhanced/api-enhanced

- Reference repository: <https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced>
- Pinned source commit inspected: `f5ce55bcb46e29c8e5350ca796fb1cc9d9914acd`
- License: MIT. The upstream license text is available at <https://raw.githubusercontent.com/NeteaseCloudMusicApiEnhanced/api-enhanced/main/LICENSE>.
- This project does not ship the upstream Node.js/Express application. Its endpoint and crypto behavior were inspected and independently implemented in `:netease-client`.

## qianqianhhh2/jianyin

- Reference repository: <https://github.com/qianqianhhh2/jianyin>
- Reference commit inspected: `ff67dec8ba49df2ffeabe1a4ff1e0503effbe0b1`
- License: GPL-3.0.
- This project was consulted for architecture and dependency comparison only. No source file or GPL dependency is copied into this project.

## ZXing core

- Artifact: `com.google.zxing:core:3.5.3`
- Used only to render the QR matrix into an Android bitmap; it does not provide a network service or a JavaScript runtime.
