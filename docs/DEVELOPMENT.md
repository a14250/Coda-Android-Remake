# Coda Android（P0/P1 复刻，已可编译出包）

Coda（macOS/iOS 原生 SwiftUI 音乐客户端）的 Android 复刻工程。设计依据见
`../docs/逆向分析-安卓复刻规格.md`，宿主契约以原项目 `PluginSDK/coda.d.ts` 为准。

## 现状

| 模块 | 状态 |
| --- | --- |
| Gradle / Compose / Media3 工程骨架 | **已编译通过**（`assembleDebug` 成功，产物 20 MB，`dev.coda.android` 0.1.1-p1，minSdk 26 / target 35） |
| 插件加载（`plugin.json` + `index.js` + `.codaplugin` zip） | 已写；示例插件已随包携带并在首启自动铺开 |
| `coda.*` 宿主桥接（WebView 同步桥 + 原生实现） | 部分：`net.fetch`、`crypto`(md5/sha/hmac/aes-dec)、`codec`(utf8/base64/hex/zlib)、`storage`、`device`、`i18n`、`log`、`ui.toast` |
| 插件链路验证 | `tools/plugin-bridge-test.js` 在 Node 里跑通 activate → `search@1` → `playback.audio@1` → 试听流 Range 206 |
| 播放状态中枢 `PlayerViewModel`（队列、进度轮询、取流、自动切歌） | 已写 |
| 正在播放页 + 迷你播放条（封面取色、歌词联动、弹簧动效） | 已写（UI 未经真机目视确认） |
| 逐行 LRC 歌词（解析 + 制作信息过滤 + 二分定位） | 已写，单测 4/4 通过 |
| Room 资料库（收藏 / 播放历史 / 歌单表） | 已写 |
| 未实现 | `net.cookies/multipart/upload`、`secrets`、`files`、`ui.openWebSession/openPage`、`aes.encrypt`、`deflate`、QMC/汽水解密、逐字歌词(YRC/QRC/KRC)、`lrcxTiming`、AutoMix、首页/榜单/歌单页面 |

### JS 引擎：为什么是 WebView 而不是 QuickJS

原设计用 `app.cash.quickjs`，编译时发现它只有 `evaluate/set(Class)/get`，宿主无法把可调用的
Java 对象注入 JS，插件里的 `coda.net.fetch()` 回不到原生侧；且没有微任务泵（无
`executePendingJob`），Promise 链跑不完。

改用系统 WebView（Chromium）：`addJavascriptInterface` 是同步桥，语义上等价于 Coda 在
JavaScriptCore 上的 `JSExport`；引擎本身是完整 ES2017+，`async/await`、Promise、迭代器都能用。
每插件一个 WebView = 一个独立 JS 上下文（等价于 Coda 每插件一个 JSC context），能力调用经
`PluginRuntime.call()` 串行。JS 完成后回调 `__native.callDone(callId, envelope)` 唤醒 Kotlin 侧。


## 构建要求

- JDK **17**（JDK 25 与 AGP 8.7 不兼容；JDK 11 跑不动 sdkmanager，class file 61.0）
- Android SDK：`platforms;android-35`、`build-tools;35.0.0`、`platform-tools`
- Gradle 8.11.1

云主机（Ubuntu 22.04）上实际可用的完整流程：

```bash
export JAVA_HOME=/home/user/jdk17            # Temurin 17.0.21.1
export PATH=$JAVA_HOME/bin:$PATH
export ANDROID_HOME=$HOME/android-sdk ANDROID_SDK_ROOT=$ANDROID_HOME

# 首次构建
$HOME/.gradle/wrapper/dists/gradle-8.11.1-bin/*/gradle-8.11.1/bin/gradle \
  --no-daemon assembleDebug testDebugUnitTest

adb install -r app/build/outputs/apk/debug/app-debug.apk
```

两个环境坑（都踩过）：

1. **沙箱出网做了 TLS 中间人**，JDK 自带 cacerts 里没有网关 CA，`PKIX path building failed`。
   解决：`keytool -importcert -noprompt -trustcacerts -alias alb-outbound-gateway \
   -file /etc/ssl/certs/mitm-ca.pem -keystore $JAVA_HOME/lib/security/cacerts -storepass changeit`
2. **`sdkmanager` 读不了空的 `HTTP_PROXY`**（`no protocol:`）且仓库元数据拉不下来。
   解决：`env -u HTTP_PROXY -u HTTPS_PROXY ...` 清空代理变量；平台包直接下官方 zip
   （`platform-35_r02.zip`、`build-tools_r35_linux.zip`）解压进 `$ANDROID_HOME/platforms|build-tools`。

## 插件源（0.2.x 新增）

右上角「插件源」→ 粘贴源地址 → 加载 → 点安装，走 下载 → sha256 校验 → 解包 → 启动。
默认源：

```
https://raw.githubusercontent.com/meizijiu-18/coda-plugins/main/index.json
```

源里有 12 个插件（网易云、QQ 音乐、酷狗、酷我、咪咕、汽水、B 站、Apple Music、Spotify、
YouTube Music、波点、ASMR）。装完第一个可用的会成为当前音源，并在下次启动时保持。

### 运行时补了什么（0.2.x）

| 能力 | 状态 |
| --- | --- |
| 域名白名单通配 | ✅ 支持 `*.music.163.com`、`*.kuwo.cn`（原来只能写精确域名，插件全被拦） |
| `crypto.aes.encrypt` | ✅ ecb/cbc，padding 可选，输出 bytes/hex/base64/utf8（网易云 weapi 签名必需） |
| `secrets` | ✅ 按插件隔离落盘 `secrets.json`（P2 未加密，P3 换 Keystore） |
| 首页内容 | ✅ 打开即拉 `coda.charts@1` + `catalog@1.getPlaylistDetail`，不再空屏 |
| `net.multipart/upload`、`files.*`、`ui.openWebSession/openPage` | ❌ 未实现：插件里的上传、本地文件导入、扫码/网页登录会失败 |
| `decrypt.lyrics`(QRC/KRC) | ❌ 未实现：逐字歌词拿不到，普通 LRC 不受影响 |

### 0.6.0：收藏可点 + 账号登录 + 会员/平台歌单

- **收藏**：播放页右上角的心真的会写库了（`favorites` 表），点一下立刻变实心、落库失败会回滚；
  「我的」里出现「我喜欢的音乐」，可整单播放
- **登录（`auth@1`）**：`我的 → 登录` 打开二维码面板。二维码不是宿主自己画的——
  插件 `createQr` 给的是平台官方扫码页地址，直接在 WebView 里加载，然后每 2 秒
  `checkLogin(key)` 轮询 waiting / scanned / confirmed / expired
- **凭据**：`coda_accounts` 偏好里按插件隔离存插件返回的 credentials 对象（宿主不解读内容）；
  每次用之前先 `restoreSession`，因为插件运行时新建 WebView 会丢内存态
- **会员与资料**：`auth@1.getProfile` + `getMembership`，账号卡显示昵称、头像、会员名
- **平台歌单**：`library@1.getUserPlaylists`，可进入、播放全部、整单导入成本地歌单
  （`catalog@1.getPlaylistDetail` 展开曲目）
- 底部第二个页签从「歌单」改为「我的」：账号 → 我喜欢的音乐 → 平台歌单 → 本地歌单

实测（Node 宿主桥，真实酷狗插件）：`createQr` 拿到 key 与官方扫码页地址，
`checkLogin` 回 `waiting`，未登录时 `getUserPlaylists` 返回空数组。

### 0.5.0：重构 + 深色 + 歌单 + 下载管理

**包名与应用名**：`applicationId` 改为 `dev.coda.remake`，launcher 名称「Coda 复刻版」，
可与原版共存安装。数据是新目录（旧 0.4.0 的收藏/歌单不会带过来，卸载前留意）。

**应用图标**：自适应图标（`mipmap-anydpi-v26`），深底 + 品牌紫渐变圆盘 + 三根白色均衡器条，
另带 monochrome 图层（Android 13 主题图标会跟着系统取色）。

**底层重构**（从"一个 Activity 画所有东西"拆成四层）：

- `ui/theme/Theme.kt`：语义色令牌（背景/卡片/抬升/分隔线/三级文字/强调/危险），
  浅色深色两套，`CodaStyle.palette` 取用；动效常量集中在 `Motion`
- `ui/components/`：`TrackRow`（含多选态）、`SelectionBar`、`CoverThumb`、`EmptyState`、
  歌单弹窗等可复用件
- `ui/screens/`：`HomeScreen` / `PlaylistsScreen` / `DownloadsScreen` / `SourcesScreen`，
  各自持有列表与多选状态
- `data/`：`DownloadCenter`（串行队列 + 进度流）、`Downloader`（SAF 落盘）、
  `LibraryRepository`（收藏/历史/歌单/下载台账）
- `MainActivity` 只剩外壳：底部四页签 + 迷你播放条 + 播放页展开

**深色模式**：跟随系统 `isSystemInDarkTheme()`，`values-night/themes.xml` 同步状态栏图标为浅色，
宿主题背景改为近黑，避免深色下闪白。

**歌单**：新建/删除/命名、详情批量移除、整单播放、多选下载；
歌单只存 `source:idText` + 展示字段，播放时按原 id 重新向插件要流。

**多选下载**：首页与歌单详情都支持长按进入多选 → 批量入队 → 下载管理页看进度。
队列串行（避免并发取流被平台限速），失败可单条重试。

**ID 修复**：酷狗等平台的歌曲 id 是 16 进制串，之前转 `Long` 会失真导致取不到流；
`Track` 增加 `idText` 保存原值，取流/建键/请词都用它。

### 0.4.0：安全区 / 底部入口 / 歌词 / 下载

- **状态栏遮挡**：首页与播放页都加了 `statusBarsPadding()` + `navigationBarsPadding()`，
  内容整体下移（顶部留 10dp），不再被状态栏和手势条压住
- **入口下移**：顶部「插件源」按钮删除，改为底部两个胶囊入口「音乐源 / 插件源」，
  前者只列已装音源与下载位置，后者才展示插件仓库
- **默认音源酷狗**：酷狗插件随包打进 `assets/plugins/kugou/`，首次启动缺哪个补哪个；
  没手动选过音源时自动 `prefer("kugou")`
- **歌词修复**：社区插件的 `plugin.json` 用 `requires` 声明能力，之前只读 `capabilities`，
  导致 `lyrics@1` 永远找不到 → 歌词恒为空。现在两者都读，且优先用**同一音源**取词
  （跨源传 songId 取不到）
- **下载**：播放页右上角下载按钮，下载当前曲目到用户选定目录；目录用 SAF
  （`ACTION_OPEN_DOCUMENT_TREE`）持久化授权，不申请存储权限
- 版本 0.4.0，versionCode 400

### 0.3.0：真机崩溃自捕获

侧载没有 logcat，所以崩溃信息由应用自己存档：`filesDir/crash/last.txt`
（线程、机型、系统版本、完整堆栈），下次启动在首页顶部显示红色横幅，点「详情」看堆栈。

同版修复的两个高危点：

- **明文音频流**：酷我/咪咕等返回 `http://` 直链，未开 `usesCleartextTraffic` 时 ExoPlayer 一律失败
- **播放无兜底**：`setMediaItem/prepare/play` 与取流全程包了 try/catch，`onPlayerError` 把
  `errorCodeName + cause` 显示在首页，不再静默或直接崩

### 真实插件实测（Node 里跑 prelude + 插件本体，同步 curl 顶替原生 net）

```
酷我 kuwo   v1.1.0  activate ok → searchSongs("周杰伦",3,0) → total=3600, 首条《晴天》
网易云 netease v1.1.0 activate ok → searchSongs("周杰伦",3,0) → total=300
```

脚本：`tools/plugin-real-search-test.js <插件目录> [关键词]`。

## 装插件

示例插件已打进 `assets/plugins/sample-previews/`，首启自动复制到私有目录，开箱即可搜。
装第三方插件仍走 adb（P0 没有设置页）：

```bash
adb push path/to/plugin/index.js   /data/local/tmp/index.js
adb push path/to/plugin/plugin.json /data/local/tmp/plugin.json
adb shell run-as dev.coda.android mkdir -p files/plugins/sample
adb shell run-as dev.coda.android cp /data/local/tmp/index.js files/plugins/sample/
adb shell run-as dev.coda.android cp /data/local/tmp/plugin.json files/plugins/sample/
```

验收用例用原仓库的 `PluginSDK/sample/`（iTunes Search + 30 秒试听），覆盖
`sources.register` / `search@1` / `playback.audio@1` / `net.fetch` 四条主链路。

无设备时的替代验证：`node tools/plugin-bridge-test.js` 会把 `prelude.js` + 示例插件放进
Node 的 vm 里跑，用同步 curl 顶替 `NativeBridge.httpFetch`，打印 activate / 搜索结果 /
音频源 / Range 探测结果。

> 注意：Apple 的 iTunes Search API 在中国区店区（`country=cn`）返回 0 条结果，
> 示例插件默认按系统语言选店区，zh 环境需要把 `country` 存成 `us` 才有歌。

## 代码地图

```
app/src/main/
  assets/prelude.js                    # coda.* 的 JS 侧实现（对应 PluginHostPreload.swift）
  assets/plugins/sample-previews/       # 随包示例插件（iTunes 试听），首启自动安装
  java/dev/coda/android/
    CodaApplication.kt                 # 插件管理器单例
    MainActivity.kt                    # 主界面：搜索/列表/迷你条 + 播放页过渡
    model/Track.kt                     # 与 Core/Models/Track.swift 同构（raw 保留插件原始 Song）
    plugin/PluginManifest.kt           # 清单、权限、能力 id
    plugin/PluginRuntime.kt            # WebView 容器 + NativeBridge（net/crypto/codec/storage）
    plugin/PluginManager.kt            # 安装、加载、search/audioUrl
    lyrics/LyricsParser.kt             # LRC 解析（对应 Core/Models/LyricsParser.swift）
    lyrics/LyricsSource.kt             # 走插件 lyrics@1.getLyrics
    data/Library.kt                     # Room：收藏/历史/歌单 + 仓库
    player/PlaybackService.kt          # Media3 ExoPlayer + MediaSession
    player/PlayerViewModel.kt          # 队列、进度、取流、自动切歌
    ui/NowPlaying.kt                    # 正在播放页（封面取色 + 歌词联动）
    ui/MiniPlayer.kt                    # 迷你播放条
    ui/CoverColor.kt                    # Palette 取色 + 亮度压制
app/src/test/java/dev/coda/android/
    LyricsParserTest.kt                 # LRC 解析单测（多时间戳/offset/二分定位/制作信息过滤）
tools/plugin-bridge-test.js             # 无设备时的插件链路验证脚本（Node vm + 同步 curl）
```

## 下一步（按规格的分期）

- ~~**P0 收尾**：编译通过~~ ✅ → 剩真机跑一遍 `PluginSDK/sample` 的接插件、搜索、播放
- **P1 收尾**：逐字歌词（YRC/QRC/KRC 走 `decrypt.lyrics`）、双语翻译行、歌词手动校准（`setLyricsTiming` 的 ±0.5s 档位）
- **P2**：首页/榜单/歌单/专辑/歌手页接 `coda.home@1` `coda.charts@1` `coda.browse@1`，资料库界面、收藏与历史页
- **P3**：解密层（`QMCDecryptor` / `QishuiAudio` / `QQMusicLyricDecoder`）、下载与缓存、登录 WebView 会话（`ui.openWebSession`）
- **P4**：AutoMix（BeatNet → ONNX Runtime Mobile）、听歌报告、频谱

> 合规提醒：上游是 AGPL-3.0-or-later，任何对外分发的衍生版本必须以同协议开源并提供源码。

## 0.7.0（700）

本轮围绕「源、登录、下载」三条卡点做收口。

### 插件源：镜像自动回退
`raw.githubusercontent.com` 在国内手机上经常直接超时。`PluginRepo.index()` 现在把地址展开成一串候选逐个试：raw 自动换写成 `cdn.jsdelivr.net/gh/OWNER/REPO@BRANCH/PATH`、`fastly.jsdelivr.net`、`gcore.jsdelivr.net`，再试原地址与 `ghfast.top` / `gh-proxy.com` 代理；全部失败才报错，且错误里带每个 host 的原因。

### 插件全部预载 + 启用/停用
12 个插件（applemusic / asmrgay / bilibili / bodian / kugou / kuwo / migu / netease / qishui / qq / spotify / youtube-music）随包打进 `assets/plugins/`，首启即装齐，不依赖网络。`PluginManager` 新增 `isEnabled/setEnabled`（prefs `disabled_ids`），音源页每个插件一行「启用/停用」，停用后不参与取流与账号列表。

### 多平台、多账号
`AccountCenter` 重写为「一个已装插件一行」：头像、昵称、会员标识、登录/退出、展开看云歌单。每个插件的凭据独立存 `coda_accounts` 的 `creds_<pluginId>`，互不覆盖，所有操作按 `pluginId` 定点绑定，不再"切了平台就串号"。

### 登录：深链不再把页面顶掉
旧版点登录直接白屏 `ERR_UNKNOWN_URL_SCHEME`——酷狗扫码页会跳 `kugou://start.weixin?...`，WebView 无权处理就把整页替换成错误页。现在 `shouldOverrideUrlLoading` 对非 http/https 一律吞掉，`onReceivedError` 不再渲染错误页，扫码轮询（2s 一次）照常工作。

### 歌单折叠
「我的」页云歌单与本地歌单都是折叠行，点一下展开/收起，箭头 `⌄ / ›` 跟随状态。

### 下载：首次引导 + 封面歌词 + 音质
- 首次点下载先问目录：`选择文件夹`（SAF，授权长期有效）或 `先用应用内目录`，只问一次，之后可在「音源」页改。
- 单曲下载弹档位选择（Hi-Res / 无损 / 极高 / 较高 / 标准），默认档位高亮。
- 「音源 → 音质」可设：在线播放音质、默认下载音质、取不到自动降档、下载附带封面与歌词。
- 运行时按 `hires → lossless → exhigh → higher → standard` 梯度取流，选中档位拿不到就降一档，界面会提示"已自动切到 X 音质"。
- 下载完成在同目录写同名 `.jpg`（封面）与 `.lrc`（歌词），换设备搬文件不丢。

### 数据库
`CodaDatabase` v3，下载台账增加 `quality` 字段（记录实际落盘档位），仍走 `fallbackToDestructiveMigration()`，升级会清空本地台账但不动已下载文件。

## 0.8.0（800）

### 状态栏 / 顶部胶囊歌词
- 媒体通知正文直接显示当前歌词行（`CodaNotificationProvider`），锁屏与状态栏下拉同步。
- 「音源 → 歌词显示」两个开关：状态栏通知歌词（默认开）、顶部胶囊歌词（悬浮窗，默认关，开时引导授权）。

### 通知四键
上一曲 / 播放暂停 / 下一曲 / 关闭，全部走 `PlaybackService` 命令通道，由 App 侧队列执行；点击通知回到播放页，划掉等于关闭。

### 登录：不再被导去下载页
扫码页在 Android WebView UA 下常被平台判定为"非官方 App"并跳应用商店。现在登录 WebView 统一用 macOS Safari UA（与桌面 Coda 一致），并拦截 apk/应用商店等下载地址，把页面留在二维码上。

### 登录能力补齐
- `crypto.rsa.encrypt`（pkcs1/oaep/oaep-sha256）、`crypto.des/tripleDes`。
- `net.cookies` 全套 + 每个插件独立 cookie 罐（`set-cookie` 不再丢，登录态才真的存得住）。
- `ui.openWebSession`：真实 WebView 登录窗（返回 cookie 并回灌插件），网易云/酷我/咪咕/QQ 的网页登录可用。
- `ui.openPage` 仍不支持（汽水音乐要完整后台网页环境），会明确提示而不是报"网络失败"。

### 下载目录
新增「歌词/封面单独建文件夹」：`歌曲/`、`歌词/`、`封面/` 三个子目录，SAF 目录里自动创建。

### 我的页
「我喜欢的音乐」（本机收藏）提到最上面，账号列表在其下。

## 0.9.4（940）

### 自建插件源（全量 12 个 + 三种登录标注）
仿照 meizi 源的格式，重新打包了全部 12 个插件，补上了上游没有的能力字段：

```
https://aka.doubaocdn.com/s/u1kXzAu0TM
```

- 每条多一个 `login: ["qr","sms","web"]`，App 直接显示「扫码 / 验证码 / 网页」标签，不用等运行时探测；
- `sha256` 按重新打包的包重算（不是抄上游的），安装时校验；
- 设置页 → 插件源 → 「用自建源」一键填入并加载，然后「全部安装」一次装齐。

| 插件 | 版本 | 登录方式 |
|---|---|---|
| 网易云 / QQ 音乐 / 咪咕 / Bilibili | 1.1.0 / 1.1.0 / 0.9.6 / 1.2.5 | 扫码 + 验证码 + 网页 |
| 酷狗 | 1.1.0 | 扫码 + 验证码 |
| 酷我 | 1.20.6 | 扫码 + 网页 |
| 波点 | 1.0.2 | 扫码 |
| 汽水 | 1.1.1 | 扫码 + 验证码（需 openPage，安卓暂不可用） |
| Apple Music / Spotify / YouTube Music | 0.2.19 / 1.0.0 / 1.2.9 | 网页 |
| ASMR 基佬中心 | 1.0.0 | 免登录 |

### 源列表
- 每个插件行显示登录方式小标签；
- 新增「全部安装」，逐个装完提示成功个数。

## 0.9.3（930）

### 扫码：二维码自己画，不再渲染平台网页
波点插件的 `createQr` 给的 `url` 是「扫码后要打开的链接」（`bodian/download.html?...`），页面本身根本没有二维码——桌面版 Coda 是把它编码成二维码显示。所以之前无论怎么放大、滚动，看到的都只是下载推广页。

现在新增离线 `assets/qr.html`（内联 qrcode.js，MIT，19KB）：
- 插件给 `url` → 用 `file:///android_asset/qr.html#<encodeURIComponent(url)>` 生成二维码位图显示；
- 插件给 `imageBase64` → 直接显示图片；
- 不再把平台网页塞进扫码框。

### 播放条与底部菜单真悬浮
- 迷你播放条 + 底部胶囊从 Column 里挪出来，叠在页面之上（`align(BottomCenter)`），玻璃透出下面的封面。
- 四个页面 `LazyColumn` 底部留白 24dp → 150dp，列表最后一行不再被压住。

### 网易云验证码失败的根因
`plugin call failed: network: No subtype found for: ""` 是 `httpFetch` 的坑：`JSONObject.optString("content-type")` 缺键时返回空串而不是 null，`"".toMediaType()` 直接抛异常。现在空串回落 `application/json`，并用 `toMediaTypeOrNull()` 兜住非法值。所有不带 Content-Type 的 POST 都受这个影响。

### 手动导入登录凭据（新）
登录面板底部新增「在电脑浏览器登录过？可以直接导入登录凭据」：
- 粘贴 JSON、填一个返回 JSON 的网址（App 自己拉）、或选本地 `.json` 文件；
- 支持裸凭据 / `{"credentials":{…}}` / `{"data":{…}}` 三种包装；
- 导入后走和扫码一样的校验（`getProfile` + `userid` 对齐），失败会明确报错；
- 配套脚本见 `tools/credential-scripts/grab.js`：在电脑浏览器登录后一键导出全量 cookie JSON（插件自己挑认识的键）。

## 0.9.2（920）

### 插件源核对（meizi 源，index.json）
`https://raw.githubusercontent.com/meizijiu-18/coda-plugins/main/index.json` 可直连，返回 12 个插件，版本与本工程内置的完全一致（无需更新）：applemusic 0.2.19 / asmrgay 1.0.0 / bilibili 1.2.5 / bodian 1.0.2 / kugou 1.1.0 / kuwo 1.20.6 / migu 0.9.6 / netease 1.1.0 / qishui 1.1.1 / qq 1.1.0 / spotify 1.0.0 / youtube-music 1.2.9。源只给 id/name/version/description/url/sha256，不含登录文档——登录契约的唯一权威仍是上游 `PluginSDK/coda.d.ts` 的 `auth@1`。

用 `__codaDescribe()` 跑过 12 个插件的真实能力，登录面板按它显示：

| 插件 | 扫码 | 验证码 | 网页登录 | 备注 |
|---|---|---|---|---|
| 酷狗 / 波点 | ✓ | 酷狗✓ | — | 扫码为主 |
| 网易云 / 咪咕 / QQ / Bilibili | ✓ | ✓ | ✓ | 三种都能用 |
| 酷我 | ✓ | — | ✓ | 网页登录会先试 openPage，失败回退 openWebSession |
| Apple Music / Spotify / YouTube Music | — | — | ✓ | 只走网页登录 |
| 汽水音乐 | — | — | — | 登录内部全部依赖 `ui.openPage`（React 页面 + 同域 fetch），安卓版未实现，面板直接说明原因 |
| ASMR 基佬中心 | — | — | — | 免登录 |

### 登录面板
- 没有可用登录方式时不再显示空 tab，直接给出原因文案（汽水就是这条）。
- `LoginOptions` 增加 `note` 字段承载这类说明。

## 0.9.1（910）

### 登录：点「完成」有反馈了
- 根因是扫码/登录页在桌面 UA 下是 980px 版面，WebView 没开 `useWideViewPort`，只显示顶部推广条（波点那个 "下载免费领会员" 就是被裁掉的页面顶部），二维码在下面看不见。
- 登录 WebView 与面板内扫码框都开 `useWideViewPort / loadWithOverviewMode / 缩放`，并在 `onPageFinished` 自动把二维码滚进视野。
- 点「完成」时先交付 cookie，再把自己拉回前台（`REORDER_TO_FRONT`），避免后台 WebView 被冻结、插件回调迟迟不执行。
- 交付结果没接收者（插件 WebView 被回收）时先缓存，下次同 id 取。
- cookie 为空时明确报「没拿到登录 cookie：请确认网页里已经登录成功」，不再静默。
- `getProfile` 改为「插件实现了才校验」；`userid` 兼容 `userId/uid/uin/mid/user_id` 五种叫法，只回 cookie 的插件也能登录。

### 播放控件：下一曲 / 上一曲真的可用
- 队列在 App 侧（每首要先向插件换直链），ExoPlayer 里只有一个 MediaItem，系统就认为没有下一首，通知只剩两键。
- 用 `ForwardingPlayer` 显式把 `SEEK_TO_NEXT/PREVIOUS` 标记为可用，并把 `seekToNext/Previous` 转给 App 侧队列；通知、锁屏、蓝牙、耳机线控全部生效。
- MediaItem 补 `mediaId`（曲目 key）与列表时长，通知进度不再显示 0:00 或直接满格。

### 液态玻璃再调
- `codaGlass` 重做五层：折射底座 + 冷色折光 + 顶部高光弧 + 斜向反光 + 渐变描边，外加 10/26dp 柔和大阴影。
- 新增 `codaGlassBar`（强边缘 + 浮起），底部胶囊与迷你播放条改用它。

### 设置页
- 底栏第四项「音源」改名「设置」，图标换成齿轮。
- 设置页三个分段：插件源 / 音源 / 下载设置（下载位置、音质、歌词显示归到最后一段），进入默认停在「音源」。
- 顶部补标题「设置 · 插件源、音源与下载」。

## 0.9.0（900）

### 底部栏：浮空液态玻璃胶囊
- 底部菜单从贴底通栏改成悬浮胶囊：左右各留 22dp、离手势条 12dp，圆角 31dp，套 `codaGlass`（竖向渐变 + 1dp 白色高光边）。
- 选中项自己一块 25dp 圆角玻璃药丸（accent 16% 底 + 临界阻尼收放），不再只有图标变色。
- 四个页面改成 `HorizontalPager`：左右滑动切页，点底栏图标带动画滚到对应页，滑动时底栏选中态跟着走。

### 全局液态玻璃
- 新增 `Modifier.codaGlass(palette, shape, strong, tint)`：半透明竖向渐变打底 + 白色渐变高光描边 + 圆角裁切（真模糊要 API 31 RenderEffect，列表里代价太高，用等效观感）。
- 首页/歌单/下载/音源/播放页/迷你条/弹层的卡片与面板共 18 处换成玻璃材质。

### 控件规范化
- 新增 `CodaSwitch`（46×28 玻璃轨 + 白色滑块）、`PillButton`、`SettingRow`。
- 音源页所有开关改成真开关（"开/关"文字删除），"停用/启用"文字按钮换成开关，"删除"改成药丸按钮。

### 播放队列
- 底部迷你条右侧补齐：上一曲 / 播放暂停 / 下一曲 / 队列，共四键。
- 新增队列页（`QueueScreen`）：显示当前队列与来源歌单，可点行跳播、行内移除、整队清空。
- 点歌单里任意一首 → 整张歌单入队（提示"已载入《X》共 N 首"）；换歌单自动整队替换。

### 登录：按契约纠偏
- 从 `Coda/PluginSDK/coda.d.ts`（`auth@1`）与 `GUIDE.md` 第 8 节逐条对齐：
  - 超时：`webLogin/sendSmsCode/smsLogin/createQr` 放宽到 600s（原统一 30s，等用户操作必被砍）。
  - 登录方式探测：插件新增 `__codaDescribe()` 自述实现了哪些成员，面板据此只显示真正支持的「扫码 / 手机号 / 网页登录」。
  - 补齐 `webLogin`（Apple Music / 咪咕 / 酷我 依赖），走真实 `openWebSession`。
  - `getProfile` 校验：拿到凭据后必须 `getProfile` 成功、`userid` 存在且与 profile 一致，否则不落库、报"平台没确认这个账号"。
  - 关面板/换方式时调 `cancelQr` / `cancelLogin`，不留半截会话。
  - `sendSmsCode` 允许返回 void（不再 `JSONObject("null")` 抛错）。
  - 扫码轮询改 3 秒一次，偶发错误容忍，连续 15 次失败才中止。

### 我的
- 「我喜欢的音乐」（本机收藏）固定在最上，账号列表在其下。
