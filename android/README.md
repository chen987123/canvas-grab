# CanvasGrab · Android

原生安卓版。贴豆老师分享链接 → 直取 CDN 上的原始文件 → 存到手机 `Download/CanvasGrab`。

- Kotlin + Jetpack Compose（Material 3，跟随系统深浅色）
- OkHttp 4.12（手动跟跳转 + 每跳重新校验域名）
- minSdk 29 / targetSdk 34，包名 `com.ayan.canvasgrab`

顶部两个 tab：**视频下载** / **图片下载**，共用一个链接输入框，切 tab 不丢内容。

## 和桌面版的对应关系

| 桌面版 | 安卓版 |
|---|---|
| `server.ts` 本地 HTTP 服务 + `/api/*` | `DownloadService`（前台服务）+ `DownloadStore`（StateFlow） |
| `ui.ts` 内联 HTML | `ui/HomeScreen.kt`（Compose） |
| 浏览器轮询 `/api/progress` | `StateFlow` 直接驱动重组，无轮询 |
| `share.ts` | `core/ShareService.kt` + `core/ShareHtmlParser.kt` + `core/ShareImageParser.kt` + `core/PlaybackDecoder.kt` |

两份实现逻辑一致，改协议要同步改。图片解析那边有个差异：安卓的 `ShareImageParser` 与桌面 `extractImages` 都是「结构化优先 + 扫描兜底」，但过滤器各写了一遍，改规则记得两边都过测试。

## 结构

```
app/src/main/java/com/ayan/canvasgrab/
├── core/
│   ├── Models.kt            数据类型 + GrabException
│   ├── ShareUrl.kt          链接归一化、多链接切分
│   ├── HttpFetcher.kt       手动跟跳转、域名白名单、体积上限
│   ├── ShareHtmlParser.kt   data-fn-args / _ROUTER_DATA 抽取，挖 video_model
│   ├── ShareImageParser.kt  creations[].image 优先，整页扫描兜底
│   ├── PlaybackDecoder.kt   AES-128-CBC 信封解密 + 地址校验
│   └── ShareService.kt      parse / parseImages / save / saveImage
├── data/
│   ├── DownloadStore.kt     Job / Item 状态，StateFlow
│   ├── OutputTarget.kt      MediaStore 写入 / SAF 写入
│   ├── CrashLog.kt          崩溃堆栈落盘
│   └── LegalStore.kt        首次启动的合规声明是否已接受
├── service/DownloadService.kt  前台服务、通知进度、WakeLock
├── ui/
│   ├── HomeScreen.kt        主界面
│   ├── LegalScreen.kt       首次启动的「使用前须知」
│   └── Theme.kt
├── MainActivity.kt          入口、分享/链接意图、目录选择
└── GrabApp.kt               全局未捕获异常处理
```

## 关键实现细节

**落盘位置**

默认写 MediaStore 的 `Download/CanvasGrab`（Android 10+ 的 scoped storage，不需要存储权限）。点「选择文件夹」走 SAF 的 `OpenDocumentTree` + `takePersistableUriPermission`，重启后权限仍有效。

文件名：

- 视频 `canvas-<vid>-<8位随机>.mp4`
- 图片 `canvas-img-<url哈希>-<6位随机>.<jpg|png|webp|gif|heic|avif>`

**图片类型靠嗅探，不信 Content-Type**

CDN 会把 PNG 挂在 `.jpeg` 地址上，`Content-Type` 有时还写 `application/octet-stream`。所以读前 16 字节判真实类型（JPEG/PNG/WebP/GIF/HEIC/AVIF），认不出才退回 `Content-Type`，再不行按 jpg 存。

**长度校验只判截断**

`saveImage` 里先读 16 字节判类型，然后**接着往下读**——不能 `mark` / `reset` 后重读，那样 `size` 会比 `Content-Length` 多出 16 字节，必然报「下载不完整」。校验条件也因此从 `size != declared` 放宽成 `size < declared`：图片尾部多几字节不影响解码，少了才是真坏。

**正则里的 `{` 必须转义**

`ShareHtmlParser.SCRIPT` 里匹配 JSON 大括号的写法是 `(\{[\s\S]*?)`，**不能**写成 `({[\s\S]*?)`。

桌面 V8 允许裸 `{` 当字面量，Android 的 ICU 正则引擎会抛 `PatternSyntaxException`；而它发生在 `<clinit>` 里会被包成 `ExceptionInInitializerError`（message 为 `null`），表现为「点下载就闪退、只看到『未知错误』」，极难定位。

同理，`Kotlin object` 里任何静态初始化的 `Regex` 一旦抛异常都是这个后果，写完先用 ICU 规则过一遍。

**图片变体怎么挑**

同一张图在页面里有多个变体，靠 `~tplv-<模板id>-<变体>.<扩展名>` 区分：

| 模板 | 体积 | 水印 |
|---|---|---|
| `a9rns2rl98-image_raw.png` | 3.87 MB | **无** |
| `a9rns2rl98-cgen_lwm3.png` | 3.89 MB | 右下角「AI 生成」 |
| `a9rns2rl98-cthumb_lwm3.png` | 99 KB | 有，且是缩略图 |
| `*.heic` | 354 KB | 同上，HEIC 封装 |

变体分散在 p3 / p6 / p11 / p26 等不同主机上，所以分组只能按 path、不能带主机。签名绑定完整 URL，改一个字符就 403，只能在页面给出的候选里挑。带水印的反而比原图大，所以**不能用体积判断哪张干净**。

## 构建

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

需要 JDK 17、Android SDK platform 34 + build-tools 34.0.0。

签名文件不在版本库里。`app/build.gradle.kts` 只在 `keystore/canvasgrab-release.jks` 存在时启用签名，否则出未签名包——所以 clone 下来直接能构建，不会因为缺文件报错。自己发版：

```bash
CANVASGRAB_STORE_PASSWORD=你的口令 CANVASGRAB_KEY_ALIAS=你的别名 ./gradlew assembleRelease
```

公开仓库里放私钥等于把应用的所有权交出去（别人可以用同一张证书签一个"升级包"覆盖你的），所以这里只放构建脚本、不放证书。

## 权限

| 权限 | 用途 |
|---|---|
| `INTERNET` | 抓分享页、拉播放信息、下载文件 |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC` | 后台下载不被杀 |
| `POST_NOTIFICATIONS` | 显示下载进度通知（Android 13+ 首次启动会弹授权） |
| `WAKE_LOCK` | 锁屏时下载不断流 |

不需要存储权限。
