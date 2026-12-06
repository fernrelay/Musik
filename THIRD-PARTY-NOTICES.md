# Third-party notices

## kugou_api

Musik compiles the SMS login, QR login, playlist and playback APIs from [kugou_api 0.2.0](https://pub.dev/packages/kugou_api/versions/0.2.0) (BSD-3-Clause) with Dart. The Android app executes the bundled script in a local WebView and sends HTTPS requests with OkHttp. Source dependencies are pinned in `kugou-client/pubspec.lock`. License texts ship in `assets/kugou/licenses.txt`.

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

## 0.9.2 discovery / presentation

Same pinned sources as below. QQMusicApi search/song models and searchID generation were inspected; simple-music Web lyric parameters, text decoding and album image URL format were inspected. Its package.json explicitly declares GPL-3.0-only. APK uses minimal Kotlin implementations, not the upstream servers or runtime engines. App additionally declares the already-used OkHttp 4.12.0 for an isolated cookie-free image client. See docs/acceptance-0.9.2/REPORT.md for endpoint choices and actual validation.

## 0.9.1 QQ Music native client references

- [L-1124/QQMusicApi](https://github.com/L-1124/QQMusicApi), commit `ba95861ee9391f5b5f60f89caa8d4de4af160c8b`, GPL-3.0-or-later. Inspected Android CGI modules, response models and session handling.
- [Yyyangshenghao/simple-music](https://github.com/Yyyangshenghao/simple-music), commit `353caf01c4ccf638c00c2caa4785a82ab3331b77`, root LICENSE: GPL v3. Inspected `server/lib/qq-client.ts`: media_mid, quality filenames and preservation of signed purl. Its Web CGI is not substituted for the Android login protocol.
- Neither upstream runtime/server is packaged or deployed. These are protocol/source references, not APK runtime dependencies. This does not by itself settle derivative-work or distribution licensing; the current deliverable is personal Debug testing, with source retained. Review licensing before redistribution.
- AndroidX Media3 1.6.1 / Room 2.7.0 / RecyclerView 1.4.0, OkHttp 4.12.0, Kotlin/coroutines: existing native dependencies remain; no Node, Python or JS engine in APK.

The local-only statements below are historical and do not describe the 0.9.1 APK, which has INTERNET permission.

网易云相关条目是阶段 3 历史核对记录。当前 `0.5.0-local-only` APK 不包含网易云入口、网络权限或这些在线依赖。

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
