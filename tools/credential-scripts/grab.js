/* Coda 复刻版 · 登录凭据导出脚本
 *
 * 用法：在电脑浏览器里登录目标平台（网页版），F12 → Console → 粘贴整段 → 回车。
 * 会在控制台打印一份 JSON 并复制到剪贴板，粘到 App 的「登录凭据 → 导入」即可。
 *
 * 为什么是全量 cookie：插件的 restoreSession 会自己挑认识的键
 * （网易云要 MUSIC_U/__csrf/userid，QQ 要 uin/qqmusic_key，酷狗要 KuGoo/userid…），
 * 导全量最稳，不用背每个平台的字段名。
 */
(() => {
  const out = {};
  (document.cookie || '').split(';').forEach((pair) => {
    const i = pair.indexOf('=');
    if (i < 1) return;
    out[pair.slice(0, i).trim()] = pair.slice(i + 1).trim();
  });
  try {
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (!/token|key|userid|uid|uin|login|auth/i.test(k)) continue;
      const v = localStorage.getItem(k);
      if (v && v.length < 2000) out[k] = v;
    }
  } catch (e) { /* 跨域或禁用 localStorage 时忽略 */ }
  const json = JSON.stringify(out, null, 2);
  console.log(json);
  try {
    copy(json);
    console.log('%c已复制到剪贴板 → 粘到 Coda 的「导入登录凭据」', 'color:#7C6CFF;font-weight:600');
  } catch (e) {
    console.log('手动复制上面的 JSON 即可');
  }
  return out;
})();
