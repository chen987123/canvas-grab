# CanvasGrab

把豆包（doubao.com）与 Dola（dola.com）分享链接里的图片、视频存成本地原始文件。Android 和 Windows 两个版本，同一套解析逻辑。

不需要登录，不读账号，不把内容传到任何第三方服务器。

| 平台 | 形态 | 语言 | 版本 |
|---|---|---|---|
| Android | APK（minSdk 29 / target 34） | Kotlin + Jetpack Compose | 1.2.1 |
| Windows | 单文件 exe，本地起 HTTP 服务 + 浏览器界面 | TypeScript（Bun 编译） | 2.0.1 |

两个版本都支持：**一条链接里的多个作品**、**多条链接一次贴进去**、视频和图片分开下载。

## 下载

从 [Releases](https://github.com/chen987123/canvas-grab/releases) 取现成的包：

- `CanvasGrab-1.2.1.apk` — 安卓，直接装
- `CanvasGrab-2.0.1-win-x64.exe` — Windows 10/11 x64，双击即用，无需装运行时

源码里不含二进制，需要自己编的话见下面「构建」。

## 支持的链接格式

只处理分享功能生成的 thread 链接：

| 站点 | 链接格式 |
|---|---|
| 国内站 | `https://www.doubao.com/thread/<id>` |
| 国际站 | `https://www.dola.com/thread/<id>` |

`<id>` 由字母、数字、下划线、连字符组成。带不带 `www` 都认，后面的 `?查询参数`、`#锚点` 会被丢掉。

豆包（doubao.com）和 Dola（dola.com）是同一套产品的两个区域版本，分享页结构一致，两端都走同一套解析。

作品页、对话页、`/chat/` 这类地址不处理——它们不带分享 id，页面里也没有完整的作品结构。

## 用法

**Android**

1. 安装后第一次打开，会先出一页「使用前须知」，勾选同意才能继续（原因见[使用边界](#使用边界)）
2. 顶部选「视频下载」或「图片下载」
3. 粘贴分享链接，一行一条，可以一次贴多条（作品页「分享 → 复制链接」拿到的就是；国内站和国际站的链接可以混着贴）
4. 选保存目录（默认 `Download/CanvasGrab`，也可以走系统文件选择器换任意目录）
5. 点「开始下载」

也支持从豆包 App 里「分享 → CanvasGrab」直接把链接带进来。

**Windows**

1. 双击 exe，会自动打开浏览器界面（地址固定 `127.0.0.1:17650`，只监听本机）
2. 同样两个 tab，贴分享链接、选目录、开始
3. 关掉浏览器页面，进程 5 秒后自己退出，不留后台

## 目录结构

```
canvas-grab/
├── android/                     安卓工程（Gradle + Compose）
│   └── app/src/main/java/com/ayan/canvasgrab/
│       ├── core/                协议层：解析、解密、下载
│       │   ├── ShareUrl.kt         链接归一化 + 多链接切分
│       │   ├── HttpFetcher.kt      手动跟跳转 + 域名白名单 + 体积上限
│       │   ├── ShareHtmlParser.kt  creations[].video 优先，整页扫描兜底
│       │   ├── ShareImageParser.kt creations[].image 优先，整页扫描兜底
│       │   ├── PlaybackDecoder.kt  AES-128-CBC 信封解密 + 地址校验
│       │   └── ShareService.kt     parse / parseImages / save
│       ├── data/                任务状态、落盘、崩溃日志、合规声明状态
│       ├── service/             前台服务、通知进度、WakeLock
│       └── ui/                  Compose 界面（含首次启动的声明页）
├── desktop/                     Windows 版（TypeScript）
│   ├── src/
│   │   ├── share.ts             与安卓 core/ 一一对应，零依赖
│   │   ├── server.ts            Bun.serve + 生命周期管理
│   │   └── ui.ts                内联界面 HTML
│   └── test/                    离线夹具 + 可选的真实页面回归
└── releases/                    构建产物（不进版本库，走 Releases）
```

## 它怎么工作的

三步，两步在解析，一步在下载。

**第一步：从分享页里挖出结构**

分享页是服务端渲染的 HTML，作品信息藏在两处：`data-fn-args` 属性（单双引号两种写法都有）、内联脚本里的 `window._ROUTER_DATA` / `_SSR_DATA`。两处都要认，按在 HTML 里出现的先后排序解析——顺序会影响多作品的编号。

视频和图片都是**结构化优先**：先在 `creation_block.creations[]`（以及 Work 内容里的 `rich_media_layout_block.media[].creation`）里按数组顺序取，取不到再退回整页扫描。结构化路径的顺序是确定的，扫描路径只是兜底。

**第二步：视频走播放接口，图片直接取字段**

视频：页面里的 `video_model.fallback_api` 指向播放信息接口。把参数改成 `logo_type=unwatermarked`、删掉 `force_fids`、`channel=no`、`codec_type=8`，返回体里 `video_list` 的每一档再按「分辨率 → 码率 → 体积」降序挑，跳过带水印标记和加密的。地址本身是 AES 信封：

```
SHA512( SHA512(seed) || SALT ) → 前 32 字节 = key(16) + iv(16)
密文去掉开头 4 字节 → AES-128-CBC 解密 → PKCS#7 去填充 → https URL
```

图片：作品的 `creation_block.creations[].image` 里直接给了几个变体，`image_ori_raw` 就是干净原图，`image_ori` / `image_thumb` 是带水印的。一条 `creation` 对应一张图，所以多图天然分好组。字段改名或页面改版时，退回整页扫描：按 `~tplv-<模板id>-<变体>.<扩展名>` 区分变体，同一张图按去掉模板段和扩展名的路径分组，组内优先 `image_raw`、跳过含 `lwm` 的。

**第三步：下载并校验**

视频查 MP4 头（偏移 4 的 `ftyp`）并对齐 `Content-Length`；图片读前 16 字节嗅探真实类型（JPEG/PNG/WebP/GIF/HEIC/AVIF），因为 CDN 有时把 PNG 挂在 `.jpeg` 地址上、`Content-Type` 也写 `application/octet-stream`。先写 `.part` 再改名，中断不留半截文件。

签名绑定完整 URL，所以不能自己拼后缀——把 `image_raw.png` 改成 `.jpeg` 会 403，只能在页面给出的候选里挑。同理，**体积不能用来判断哪张干净**：实测带水印的 `cgen_lwm3.png` 比干净原图还大 15 KB。

## 使用边界

这一节不是免责声明，是把规则讲清楚——因为「去掉水印之后要做什么」是有明文规定的。

《人工智能生成合成内容标识办法》（国家互联网信息办公室、工业和信息化部、公安部、国家广播电视总局，2025 年 9 月 1 日施行）：

> **第九条** 用户申请服务提供者提供没有添加显式标识的生成合成内容的，服务提供者可以在通过用户协议明确用户的标识义务和使用责任后，提供不含显式标识的生成合成内容，并依法留存提供对象信息等相关日志不少于六个月。
>
> **第十条** 用户使用网络信息内容传播服务发布生成合成内容的，应当主动声明并使用服务提供者提供的标识功能进行标识。
> 任何组织和个人不得恶意删除、篡改、伪造、隐匿本办法规定的生成合成内容标识，不得为他人实施上述恶意行为提供工具或者服务，不得通过不正当标识手段损害他人合法权益。

豆包官方的说明也是这个口径（摘自其「AI 生成水印设置」页面，原文照录）：

> 根据法律法规要求，……平台应当在 AI 生成合成内容上添加显式标识（即"AI 生成"水印），向公众进行提示。经过你的申请，平台可以向用户提供未添加显式标识的 AI 生成合成内容。如你后续使用网络信息内容传播服务发布 AI 生成合成内容，请注意，你还需主动声明并使用传播平台提供的标识功能进行标识。你理解并承诺，如你未按照法律法规要求在 AI 生成合成内容上添加显式标识，导致公众混淆或者误认，因此所发生的后果和责任均由你自行承担。

也就是说：**拿掉水印这个动作，豆包自己就提供了开关；但标识义务没有消失，它从平台转到了你身上。**

所以这个工具只做一件事——把你自己账号下已经生成、并且你有权处理的内容存到本地。使用它意味着你同意：

- 只处理你自己创作、或已取得权利人授权的内容；
- 不把结果用于搬运、洗稿、冒充真人创作，或规避平台查重；
- 再发布到任何公开渠道时，自己声明这是 AI 生成的内容；
- 不把本工具用于商业用途。

不提供批量采集他人作品的能力，也不做绕过登录、破解账号之类的功能。

## 声明

**一、非官方项目**

本项目是个人开发的开源工具，与豆包及其运营方、关联公司**没有任何隶属、合作、
授权或背书关系**。项目名、代码、界面均不代表官方立场。

本项目不包含、不调用任何平台的私有 SDK，不内置任何平台的商标、图标或界面素材
（`android/app/src/main/res/` 下只有自制矢量图，仓库内没有任何位图）。

**二、商标与著作权归属**

文中出现的平台名称、产品名称、商标，归各自权利人所有，此处仅用于客观描述本工具
所处理的链接格式。引用的法条与平台公开说明，著作权归原发布方，仅作事实转述。

用户通过本工具保存的内容，其著作权归原权利人；本工具不主张任何权利，也不存储、
不上传、不中转这些内容。

**三、侵权投诉与下架**

如果权利人认为本项目（含代码、文档、示例）侵犯了其合法权益，请在本仓库提交
Issue，标题以「侵权投诉」开头，并附上：

1. 权利人的身份说明与联系方式；
2. 主张权利的作品或标识，以及权属证明；
3. 涉嫌侵权在本仓库中的具体位置（文件路径、行号、Release 版本号）；
4. 一份声明，确认所述内容真实、且你有权代表权利人提出。

收到材料后我会在 **3 个工作日内**回复，核实成立的会在 **7 个工作日内**处理：
删除相关代码或文档、下架对应的 Release、必要时归档整个仓库。

如果情况紧急（例如涉及正在传播的侵权内容），在 Issue 标题注明「紧急」，我会优先处理。
如果涉及整仓下架而你希望走正式渠道，也可以直接向 GitHub 提交 DMCA 通知，
GitHub 会转达，我会配合。

**四、不提供担保**

本工具按「现状」提供。作者不对可用性、准确性、合法性作任何承诺，也不对使用本工具
产生的任何直接或间接后果负责。使用前请阅读软件内的「使用前须知」。

## 构建

**Android**

需要 JDK 17、Android SDK（platform 34 + build-tools 34.0.0）。

```bash
cd android
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

签名文件（`keystore/*.jks`）不在版本库里——公开仓库放私钥不是好习惯。`app/build.gradle.kts` 会在 keystore 存在时才启用签名，没有就出未签名包，所以 clone 下来直接能构建。自己发版就把证书放进去，口令走环境变量：

```bash
CANVASGRAB_STORE_PASSWORD=你的口令 CANVASGRAB_KEY_ALIAS=你的别名 ./gradlew assembleRelease
```

**Windows**

需要 [Bun](https://bun.sh) 1.1+。

```bash
cd desktop
bun install          # 没有依赖，只是生成 lockfile
bun run src/server.ts          # 开发模式，直接跑
bun build --compile --minify src/server.ts --outfile dist/CanvasGrab.exe
```

## 测试

```bash
cd desktop
node --experimental-strip-types test/parse.test.ts
```

跑的是离线夹具（`test/fixtures/`），不发网络请求，覆盖：两个站点的链接归一化、多链接切分、同一 vid 去重、非法 vid 丢弃、单双引号两种 `data-fn-args`、结构化容器（`creations[]` / `media[].creation.video`）按数组顺序收集、三个来源各取一张图、`image_raw` 优先、装饰图（头像 / bot 图标）被过滤。

想拿真实分享页回归，把页面存成文件后：

```bash
CANVAS_GRAB_REAL_VIDEO=/path/video.html CANVAS_GRAB_REAL_IMAGE=/path/image.html \
  node --experimental-strip-types test/parse.test.ts
```

`test/live.mjs` 会真的走一遍网络（解析 + 可选下载），调试协议变化时用：

```bash
node --experimental-strip-types test/live.mjs <分享链接> video
DOWNLOAD=1 node --experimental-strip-types test/live.mjs <分享链接> image
```

## 已知限制

- 只认 `/thread/<id>` 形式的分享链接（doubao.com / dola.com），作品页、对话页的地址不处理；
- 国际站只在代码层做了支持，没有用真实链接做端到端回归——手上有 dola 分享链接的话，跑一次 `test/live.mjs` 就能确认；
- 单次最多解析 20 个视频 / 60 张图片，视频单文件上限 1 GB、图片 32 MB；
- 图片如果页面里只给了带水印变体，会跳过并在结果里提示，不会拿水印图凑数；
- 平台改协议就得改解析，`share.ts` 和 `ShareService.kt` 是两份实现，改一处记得同步另一处；
- 桌面版只在 Windows 上验证过。`share.ts` 本身不依赖 Bun 专有 API（用的是 `fetch` 和 `node:crypto`），理论上 Linux/macOS 也能跑，但 `server.ts` 里的窗口、文件夹选择、进程清理是 Windows 专用的。

## License

[CanvasGrab 开源非商业许可 1.1](LICENSE) —— **源码全开，可以二开和修 bug，但不可商用。**

**可以**：获取、运行、读源码、改源码（二次开发、修缺陷、适配自己的环境）、再发布
原版或修改版（含编译后的 APK / exe）。

**必须**：保留版权声明和本许可、保留软件内的「使用前须知」原文；修改版要在仓库首页
和软件里注明「本项目基于 CanvasGrab 修改」并附原仓库地址，说明改了什么；不得暗示
原作者为你的版本背书。

**不可以**：任何商业用途（销售、出租、随商品捆绑、嵌入含广告或付费墙的产品、做代
下载服务）；为分发本身收费；删掉或弱化「使用前须知」。

为什么不是 MIT：MIT 连商用都放开了。这个工具处理的是 AI 生成内容的水印，一旦被拿
去做生意，性质就从「个人备份自己的作品」变成「为他人提供去标识工具」，前面
[使用边界](#使用边界) 里那两条法规会直接适用。开放源码、鼓励二开，但把商用这一条
留住，是为了让作者不至于替别人的生意担责。


法条与平台说明的引用仅作事实转述，著作权归原发布方。
