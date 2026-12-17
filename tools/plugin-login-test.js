// 用真实第三方插件（酷我 / 网易云）跑一遍宿主桥接，验证 prelude 与插件契约是否对得上。
// 用法: node /tmp/plugtest.js <插件目录> [关键词]
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const crypto = require('crypto');
const zlib = require('zlib');
const { execFileSync } = require('child_process');

const dir = process.argv[2];
const keyword = process.argv[3] || '周杰伦';
const sandboxRoot = '/home/user/Doubao/chats/38460996630459138/coda-android/app/src/main';
const prelude = fs.readFileSync(path.join(sandboxRoot, 'assets/prelude.js'), 'utf8');
const manifest = JSON.parse(fs.readFileSync(path.join(dir, 'plugin.json'), 'utf8'));
const pluginJs = fs.readFileSync(path.join(dir, manifest.main || 'index.js'), 'utf8');
const sourceId = (manifest.sources && manifest.sources[0] && manifest.sources[0].id) || manifest.id;

const results = new Map();
const store = new Map();
const secrets = new Map();

function latin1ToBuffer(s) {
  const b = Buffer.alloc(s.length);
  for (let i = 0; i < s.length; i++) b[i] = s.charCodeAt(i) & 255;
  return b;
}
function bufferToLatin1(b) { return b.toString('latin1'); }

const native = {
  appVersion: () => '0.2.0-p2',
  deviceId: () => 'test-device',
  language: () => 'zh-CN',
  httpFetch: (reqJson) => {
    const req = JSON.parse(reqJson);
    const out = '/tmp/pt_payload.bin';
    const args = ['-s', '-L', '--max-time', '20', '-o', out, '-w', '%{http_code}', '-X', (req.method || 'GET')];
    for (const [k, v] of Object.entries(req.headers || {})) args.push('-H', k + ': ' + v);
    if (req.body) args.push('--data-binary', req.body);
    args.push(req.url);
    try {
      const code = Number(execFileSync('curl', args).toString().trim());
      const buf = fs.readFileSync(out);
      return JSON.stringify({ status: code, statusText: '', ok: code >= 200 && code < 300, url: req.url, base64: buf.toString('base64'), headers: {} });
    } catch (e) {
      return JSON.stringify({ error: 'network:' + e.message });
    }
  },
  hash: (alg, data) => {
    const a = { md5: 'md5', sha1: 'sha1', sha256: 'sha256', sha384: 'sha384', sha512: 'sha512' }[alg.toLowerCase()] || 'sha512';
    return crypto.createHash(a).update(latin1ToBuffer(data)).digest('hex');
  },
  hmac: (alg, key, data) => {
    const a = { md5: 'md5', sha1: 'sha1', sha256: 'sha256', sha384: 'sha384', sha512: 'sha512' }[alg.toLowerCase()] || 'sha512';
    return crypto.createHmac(a, latin1ToBuffer(key)).update(latin1ToBuffer(data)).digest('hex');
  },
  aesDecrypt: (data, key, mode, iv) => {
    const alg = 'aes-' + (key.length * 8) + '-' + mode.toLowerCase();
    const d = crypto.createDecipheriv(alg, latin1ToBuffer(key), iv ? latin1ToBuffer(iv) : null);
    return bufferToLatin1(Buffer.concat([d.update(latin1ToBuffer(data)), d.final()]));
  },
  aesEncrypt: (data, key, mode, iv, padding, output) => {
    const alg = 'aes-' + (key.length * 8) + '-' + mode.toLowerCase();
    const d = crypto.createCipheriv(alg, latin1ToBuffer(key), iv ? latin1ToBuffer(iv) : null);
    d.setAutoPadding(!!padding);
    const enc = Buffer.concat([d.update(latin1ToBuffer(data)), d.final()]);
    if (output === 'hex') return enc.toString('hex');
    if (output === 'base64') return enc.toString('base64');
    return bufferToLatin1(enc);
  },
  secretsGet: (k) => (secrets.has(k) ? secrets.get(k) : null),
  secretsSet: (k, v) => { secrets.set(k, v); },
  secretsRemove: (k) => { secrets.delete(k); },
  inflate: (b64) => bufferToLatin1(zlib.inflateSync(Buffer.from(b64, 'base64'))),
  storageGet: (k) => (store.has(k) ? store.get(k) : null),
  storageSet: (k, v) => { store.set(k, v); },
  storageRemove: (k) => { store.delete(k); },
  storageKeys: () => Array.from(store.keys()).join(','),
  decryptLyrics: () => null,
  toast: (t) => console.log('[toast]', t),
  log: (lv, m) => console.log('[log:' + lv + ']', String(m).slice(0, 160)),
  callDone: (id, env) => { results.set(id, env); },
};

const sandbox = { console, Promise, JSON, Math, Date, Error, Map, Set, Array, Object, String, Number, Boolean, RegExp,
  setTimeout, clearTimeout, encodeURIComponent, decodeURIComponent, isNaN, parseInt, parseFloat, Uint8Array, ArrayBuffer, TextDecoder, TextEncoder };
sandbox.globalThis = sandbox;
sandbox.window = sandbox;
sandbox.__native = native;
vm.createContext(sandbox);
vm.runInContext(`window.__pluginId=${JSON.stringify(manifest.id)};window.__pluginVersion="1";`, sandbox);
vm.runInContext(prelude, sandbox, { filename: 'prelude.js' });
vm.runInContext('var module={exports:{}};var exports=module.exports;', sandbox);
vm.runInContext(pluginJs, sandbox, { filename: 'plugin.js' });

function waitFor(id, ms) {
  return new Promise((resolve, reject) => {
    const t0 = Date.now();
    (function tick() {
      if (results.has(id)) return resolve(results.get(id));
      if (Date.now() - t0 > ms) return reject(new Error('timeout ' + id));
      setTimeout(tick, 50);
    })();
  });
}

(async () => {
  console.log('插件:', manifest.id, '| 源:', sourceId);
  vm.runInContext('__codaActivate();', sandbox);
  const act = JSON.parse(await waitFor('activate', 20000));
  console.log('activate =>', act.ok ? 'ok' : 'ERR ' + act.error);
  if (!act.ok) process.exit(1);

  // 二维码登录：createQr -> checkLogin
  vm.runInContext(`__codaInvoke("q1", ${JSON.stringify(sourceId)}, "auth@1", "createQr", []);`, sandbox);
  const q = JSON.parse(await waitFor('q1', 45000));
  if (!q.ok) { console.log('createQr => ERR', q.error); process.exit(1); }
  const ticket = JSON.parse(q.value);
  console.log('createQr => key=%s url=%s prompt=%s', String(ticket.key).slice(0, 12) + '…', ticket.url, ticket.prompt);

  sandbox.__key = ticket.key;
  vm.runInContext(`__codaInvoke("q2", ${JSON.stringify(sourceId)}, "auth@1", "checkLogin", [__key]);`, sandbox);
  const c = JSON.parse(await waitFor('q2', 30000));
  console.log('checkLogin =>', c.ok ? JSON.parse(c.value).status : 'ERR ' + c.error);

  // 未登录状态下 library 应当报错（说明确实走了鉴权）
  vm.runInContext(`__codaInvoke("l1", ${JSON.stringify(sourceId)}, "library@1", "getUserPlaylists", []);`, sandbox);
  const l = JSON.parse(await waitFor('l1', 30000));
  console.log('getUserPlaylists(未登录) =>', l.ok ? 'ok ' + String(l.value).slice(0, 80) : 'ERR ' + l.error);
})().catch((e) => { console.error('FAIL', e.message); process.exit(1); });
