# 登录凭据导出脚本

安卓端有些平台的登录页在 WebView 里走不通（风控、深链、后台网页），最稳的办法是
**在电脑浏览器里登录一次，把登录凭据导出成 JSON，再导入 App**。

## 步骤

1. 电脑浏览器打开下表的网页版并登录；
2. F12 → Console，粘贴 `grab.js` 的全部内容，回车；
3. 控制台会打印 JSON 并自动复制；
4. 手机 App → 我的 → 对应音源「登录」→ 底部「在电脑浏览器登录过？可以直接导入登录凭据」→ 粘贴 → 导入。

## 各平台网页登录地址

| 插件 | 网页登录地址 | 关键 cookie |
|---|---|---|
| 网易云音乐 `netease` | https://music.163.com | `MUSIC_U`、`__csrf`、`userid` |
| QQ 音乐 `qq` | https://y.qq.com | `uin`、`qqmusic_key`、`qm_keyst` |
| 酷狗音乐 `kugou` | https://www.kugou.com | `KuGoo`、`userid`、`token`（扫码更省事） |
| 酷我音乐 `kuwo` | https://www.kuwo.cn | `kw_token`、`userid` |
| 波点音乐 `bodian` | 无网页版，只能扫码 | — |
| 咪咕音乐 `migu` | https://music.migu.cn | `SESSION`、`userid` |
| Bilibili `bilibili` | https://www.bilibili.com | `SESSDATA`、`bili_jct`、`DedeUserID` |
| Apple Music / Spotify / YouTube Music | 各自官网 | 走 App 内「网页登录」即可 |

> 导全量 cookie 就行，插件会自己挑。导入后 App 会调 `getProfile` 验一次，验不过会直接报错，不会假装登录成功。

## 用网址导入（可选）

把 JSON 放到任意可访问的地址（gist / 自建静态站），在导入框里直接填这个网址，
App 会自己拉取。适合在多台设备间复用同一份凭据。
