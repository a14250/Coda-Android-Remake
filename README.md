# Coda 复刻版 · Coda-Android-Remake

把 [Coda](https://github.com/meizijiu-18/Coda)（SwiftUI 原生音乐客户端，iOS / macOS）做源码级逆向，用 **Kotlin + Jetpack Compose** 重写的 Android 客户端。保留原作的插件化音源架构、界面语言与交互质感，实现全部重写。

> 当前版本：**0.9.9**
> 包名 `dev.coda.remake`　桌面名「Coda 复刻版」　minSdk 26 / targetSdk 35

## 截图

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/home.jpg" width="250"><br><sub>首页 · 榜单与迷你播放条</sub></td>
    <td align="center"><img src="docs/screenshots/player.jpg" width="250"><br><sub>正在播放 · 封面取色与歌词</sub></td>
    <td align="center"><img src="docs/screenshots/sources.jpg" width="250"><br><sub>设置 · 音源与下载</sub></td>
  </tr>
</table>

## 特性

- **插件化音源**：沿用 Coda 插件规范（`coda.*` 运行时 API、`auth@1`、`search@1`、`playback.audio` 等能力），每个插件跑在独立 JS 沙箱里，可安装、停用、卸载、切换当前音源。
- **音源完全自选**：出厂不携带任何音源。支持从本地 `.json` 插件包导入（一个包可含多个插件），也支持自己填插件源地址（`index.json`）。
- **多平台账号**：扫码登录 / 手机号登录 / 网页登录（WebView 收 Cookie）三种方式，凭据只存本机、按插件隔离。
- **播放**：ExoPlayer + MediaSessionService，锁屏与通知栏四键、状态栏歌词、播放队列；迷你播放条左右滑动切歌，切歌即时静音、等取流完成再出声。
- **音质**：取流与下载都按档位梯度自动降档（极高 → 较高 → 高 → 标准），并如实提示实际档位。
- **界面**：实时液态玻璃（磨砂 / 通透 / 实色三档，透明度与模糊半径可调）、封面取色、底部胶囊导航（可拖动跟手翻页）、深浅色适配。
- **下载**：SAF 选目录，按歌曲 / 歌词 / 封面分目录，支持多选批量下载。
- **其它**：本机收藏与歌单、榜单浏览、崩溃捕获、明文流量放行、插件源镜像回退。

## 构建

需要 JDK 17、Android SDK（platform 35、build-tools 35）、Gradle 8.11.1。

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
gradle assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

仓库不含 Gradle Wrapper，请用本机 Gradle 8.11.1，或自行 `gradle wrapper` 生成。

## 安装

到 [Releases](../../releases) 下载最新的 `Coda-Remake-<版本>-debug.apk` 侧载安装。

首次启动时音源列表是空的，需在「设置 → 插件源 → 从本地导入插件包」导入自己的插件包，之后才能搜索与播放。

## 插件

插件是独立于本仓库的第三方代码，遵循 Coda PluginSDK 的契约（见上游 `PluginSDK/coda.d.ts`）。本仓库不附带、不分发任何插件、插件包或音源索引；插件对第三方平台的访问由其自身实现，与本项目无关。

开发笔记与逆向记录见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

## 免责声明

- 仅用于学习与个人研究，**不得商用**，不提供、不托管、不分发任何音乐内容。
- 通过插件访问的第三方平台内容版权归平台与权利人所有，请遵守对应平台服务条款，支持正版。
- 使用本软件产生的后果由使用者自行承担。

## 许可证

本项目衍生自 Coda，遵循 **GNU Affero General Public License v3.0 or later**（见 [LICENSE](LICENSE)）。分发衍生版本须同样以 AGPL-3.0-or-later 开源并保留原始版权声明。

上游：Coda © 其作者，AGPL-3.0-or-later。
