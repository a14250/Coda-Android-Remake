// 用 Node 把 prelude.js + 示例插件跑一遍，验证"插件契约 → 宿主桥 → 取流"这条链。
// __native 用 Node 的 fetch 实现，语义对齐 Kotlin 侧 NativeBridge。
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const root = '/home/user/Doubao/chats/38460996630459138/coda-android/app/src/main';
const prelude = fs.readFileSync(path.join(root, 'assets/prelude.js'), 'utf8');
const pluginJs = fs.readFileSync(path.join(root, 'assets/plugins/sample-previews/index.js'), 'utf8');
const manifest = JSON.parse(fs.readFileSync(path.join(root, 'assets/plugins/sample-previews/plugin.json'), 'utf8'));

const results = new Map();
let lastDone = null;

const sandbox = {
  console,
  Promise, JSON, Math, Date, Error, Map, Array, Object, String, Number, Boolean,
  setTimeout, clearTimeout, encodeURIComponent, decodeURIComponent, isNaN, parseInt, parseFloat,
};
sandbox.globalThis = sandbox;
sandbox.window = sandbox;

const native = {
  appVersion: () => '0.1.1-p1',
  deviceId: () => 'test-device',
  language: () => 'zh-CN',
  httpFetch: (reqJson) => {
    // Kotlin 侧 NativeBridge.httpFetch 是同步的（跑在 WebView 的 JavaBridge 线程上），
    // 这里用同步 curl 模拟，保证时序一致。
    const { execFileSync } = require('child_process');
    const req = JSON.parse(reqJson);
    const out = '/tmp/hb_payload.bin';
    const args = ['-s', '-L', '--max-time', '20', '-o', out, '-w', '%{http_code}',
      '-X', (req.method || 'GET')];
    for (const [k, v] of Object.entries(req.headers || {})) args.push('-H', k + ': ' + v);
    if (req.body) args.push('--data-binary', req.body);
    args.push(req.url);
    try {
      const code = Number(execFileSync('curl', args).toString().trim());
      const buf = fs.readFileSync(out);
      return JSON.stringify({
        status: code, statusText: '', ok: code >= 200 && code < 300, url: req.url,
        base64: buf.toString('base64'), headers: {},
      });
    } catch (e) {
      return JSON.stringify({ error: 'network:' + e.message });
    }
  },
  hash: () => 'deadbeef',
  hmac: () => 'deadbeef',
  aesDecrypt: () => '',
  inflate: () => '',
  storageGet: (k) => (k === 'country' ? 'us' : null),
  storageSet: () => {},
  storageRemove: () => {},
  storageKeys: () => '',
  decryptLyrics: () => null,
  toast: (t) => console.log('[toast]', t),
  log: (lv, msg) => console.log('[log:' + lv + ']', msg),
  callDone: (id, envelope) => {
    results.set(id, envelope);
    if (lastDone) lastDone(id, envelope);
  },
};

function global(name) { return sandbox[name] || eval(name); }
sandbox.__native = native;

vm.createContext(sandbox);

vm.runInContext('window.__pluginId="sample-previews";window.__pluginVersion="1.0.0";', sandbox);
vm.runInContext(prelude, sandbox, { filename: 'prelude.js' });
vm.runInContext('var module={exports:{}};var exports=module.exports;', sandbox);
vm.runInContext(pluginJs, sandbox, { filename: 'plugin.js' });

function waitFor(id, ms) {
  return new Promise((resolve, reject) => {
    const started = Date.now();
    const tick = () => {
      if (results.has(id)) return resolve(results.get(id));
      if (Date.now() - started > ms) return reject(new Error('timeout waiting ' + id));
      setTimeout(tick, 50);
    };
    tick();
  });
}

(async () => {
  console.log('manifest id =', manifest.id, '| main =', manifest.main, '| hosts =', manifest.hosts.join(','));
  vm.runInContext('__codaActivate();', sandbox);
  const act = JSON.parse(await waitFor('activate', 20000));
  console.log('activate =>', act.ok ? 'ok' : 'error: ' + act.error);

  vm.runInContext(
    '__codaInvoke("c1","sample-previews","search@1","searchSongs",["adele",5,0]);', sandbox);
  const search = JSON.parse(await waitFor('c1', 40000));
  if (!search.ok) { console.log('search => error:', search.error); return; }
  const page = JSON.parse(search.value);
  console.log('search => total=%s hasMore=%s items=%d', page.total, page.hasMore, page.items.length);
  const first = page.items[0];
  console.log('first song =>', JSON.stringify({ id: first.id, title: first.title, artists: first.artists, durationMs: first.durationMs, cover: !!first.coverUrl, preview: !!(first.data && first.data.preview) }));

  sandbox.__tmpArgs = [first, 'standard'];
  vm.runInContext(
    '__codaInvoke("c2","sample-previews","playback.audio@1","getAudioSource", __tmpArgs);', sandbox);
  const audio = JSON.parse(await waitFor('c2', 40000));
  if (!audio.ok) { console.log('audio => error:', audio.error); return; }
  const src = JSON.parse(audio.value);
  console.log('audio =>', src.quality, src.format, src.url ? src.url.slice(0, 62) + '…' : 'NO URL');

  // 顺带验证 preview 真能 206 分段拉流（Media3 需要 range 支持）
  const head = await fetch(src.url, { headers: { Range: 'bytes=0-1023' } });
  console.log('range probe =>', head.status, head.headers.get('content-range') || '(no content-range)', head.headers.get('content-type'));
})().catch((e) => { console.error('FAIL', e.message); process.exit(1); });
