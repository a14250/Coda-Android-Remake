/*
 * Coda Android 宿主前置脚本。
 * 对应 Coda 的 Sources/Coda/Core/Plugins/PluginHostPreload.swift：
 * 把原生能力包装成 PluginSDK/coda.d.ts 里描述的 `coda` 对象。
 *
 * 约定：JS 侧的"字节"用 latin1 字符串表示（每个字符 0-255），与原生桥接互通。
 */
(function () {
  var registry = {};
  var __uiSeq = 0;
  var __uiPending = {};

  // 原生侧登录网页会话结束后回调这里（跨进程序列化，只传 JSON 字符串）
  window.__uiDone = function (id, json) {
    var slot = __uiPending[id];
    if (!slot) return;
    delete __uiPending[id];
    var value;
    try { value = JSON.parse(json); } catch (e) { slot.reject(e); return; }
    if (value && value.error) slot.reject(new Error(value.error));
    else slot.resolve(value);
  };

  var B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

  function b64encode(latin1) {
    var out = '', i;
    for (i = 0; i < latin1.length; i += 3) {
      var c1 = latin1.charCodeAt(i) & 255;
      var c2 = i + 1 < latin1.length ? latin1.charCodeAt(i + 1) & 255 : NaN;
      var c3 = i + 2 < latin1.length ? latin1.charCodeAt(i + 2) & 255 : NaN;
      out += B64.charAt(c1 >> 2);
      out += B64.charAt(((c1 & 3) << 4) | (isNaN(c2) ? 0 : c2 >> 4));
      out += isNaN(c2) ? '=' : B64.charAt(((c2 & 15) << 2) | (isNaN(c3) ? 0 : c3 >> 6));
      out += isNaN(c3) ? '=' : B64.charAt(c3 & 63);
    }
    return out;
  }

  function b64decode(text) {
    var clean = text.replace(/[^A-Za-z0-9+/=]/g, ''), out = '', i, buf = 0, bits = 0;
    for (i = 0; i < clean.length; i++) {
      var ch = clean.charAt(i);
      if (ch === '=') break;
      var v = B64.indexOf(ch);
      if (v < 0) continue;
      buf = (buf << 6) | v; bits += 6;
      if (bits >= 8) { bits -= 8; out += String.fromCharCode((buf >> bits) & 255); }
    }
    return out;
  }

  function utf8ToLatin1(text) {
    var out = '', i, c;
    for (i = 0; i < text.length; i++) {
      c = text.charCodeAt(i);
      if (c < 0x80) out += String.fromCharCode(c);
      else if (c < 0x800) out += String.fromCharCode(0xc0 | (c >> 6), 0x80 | (c & 63));
      else if (c >= 0xd800 && c <= 0xdbff) {
        var c2 = text.charCodeAt(++i);
        var cp = 0x10000 + ((c - 0xd800) << 10) + (c2 - 0xdc00);
        out += String.fromCharCode(0xf0 | (cp >> 18), 0x80 | ((cp >> 12) & 63), 0x80 | ((cp >> 6) & 63), 0x80 | (cp & 63));
      } else out += String.fromCharCode(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63));
    }
    return out;
  }

  function latin1ToUtf8(bytes) {
    var out = '', i = 0, c;
    while (i < bytes.length) {
      c = bytes.charCodeAt(i++) & 255;
      if (c < 0x80) out += String.fromCharCode(c);
      else if (c < 0xe0) out += String.fromCharCode(((c & 31) << 6) | (bytes.charCodeAt(i++) & 63));
      else if (c < 0xf0) out += String.fromCharCode(((c & 15) << 12) | ((bytes.charCodeAt(i++) & 63) << 6) | (bytes.charCodeAt(i++) & 63));
      else {
        var cp = ((c & 7) << 18) | ((bytes.charCodeAt(i++) & 63) << 12) | ((bytes.charCodeAt(i++) & 63) << 6) | (bytes.charCodeAt(i++) & 63);
        cp -= 0x10000;
        out += String.fromCharCode(0xd800 + (cp >> 10), 0xdc00 + (cp & 1023));
      }
    }
    return out;
  }

  // WebView 的 addJavascriptInterface 对象不是普通函数对象，不能用 apply/call 动态转发，
  // 这里逐个包一层具名函数（同步返回，与 JavaScriptCore 的 JSExport 一致）。
  var NATIVE = {
    appVersion: function () { return __native.appVersion(); },
    deviceId: function () { return __native.deviceId(); },
    language: function () { return __native.language(); },
    httpFetch: function (a) { return __native.httpFetch(a); },
    hash: function (a, b) { return __native.hash(a, b); },
    hmac: function (a, b, c) { return __native.hmac(a, b, c); },
    aesDecrypt: function (a, b, c, d) { return __native.aesDecrypt(a, b, c, d); },
    aesEncrypt: function (a, b, c, d, e, f) { return __native.aesEncrypt(a, b, c, d, e, f); },
    secretsGet: function (a) { return __native.secretsGet(a); },
    secretsSet: function (a, b) { return __native.secretsSet(a, b); },
    secretsRemove: function (a) { return __native.secretsRemove(a); },
    inflate: function (a) { return __native.inflate(a); },
    storageGet: function (a) { return __native.storageGet(a); },
    storageSet: function (a, b) { return __native.storageSet(a, b); },
    storageRemove: function (a) { return __native.storageRemove(a); },
    storageKeys: function () { return __native.storageKeys(); },
    decryptLyrics: function (a, b) { return __native.decryptLyrics(a, b); },
    toast: function (a) { return __native.toast(a); },
    log: function (a, b) { return __native.log(a, b); },
    rsaEncrypt: function (a, b, c) { return __native.rsaEncrypt(a, b, c); },
    desCrypt: function (a, b, c, d, e, f, g, h) { return __native.desCrypt(a, b, c, d, e, f, g, h); },
    cookiesList: function (a) { return __native.cookiesList(a); },
    cookiesGet: function (a, b) { return __native.cookiesGet(a, b); },
    cookiesSet: function (a) { return __native.cookiesSet(a); },
    cookiesRemove: function (a, b) { return __native.cookiesRemove(a, b); },
    cookiesClear: function () { return __native.cookiesClear(); },
    openWebSession: function (a, b) { return __native.openWebSession(a, b); },
    callDone: function (a, b) { return __native.callDone(a, b); }
  };

  // BytesLike 可能是字符串或 Uint8Array，统一成 latin1 字符串后再过桥
  function latin1(v) {
    if (v === null || v === undefined) return '';
    if (typeof v === 'string') return v;
    if (v && typeof v.length === 'number') {
      var out = '';
      for (var i = 0; i < v.length; i++) out += String.fromCharCode(v[i] & 255);
      return out;
    }
    return String(v);
  }

  function encodeOut(raw, output) {
    if (!output || output === 'bytes') return raw;
    if (output === 'hex') return coda.codec.hex.encode(raw);
    if (output === 'base64') return coda.codec.base64.encode(raw);
    if (output === 'utf8') return latin1ToUtf8(raw);
    return raw;
  }

  function desCrypt(data, key, opts, encrypt, triple) {
    opts = opts || {};
    var padded = opts.padding === false || opts.padding === 'none' ? false : true;
    var raw = native('desCrypt', latin1(data), latin1(key), opts.mode || 'cbc',
      opts.iv ? latin1(opts.iv) : '', padded, encrypt, triple, opts.output || 'bytes');
    return opts.output && opts.output !== 'bytes' ? raw : raw;
  }

  function native(name) {
    var f = NATIVE[name];
    if (!f) throw new Error('unknown native: ' + name);
    return f.apply(null, Array.prototype.slice.call(arguments, 1));
  }

  function makeHeaders(raw) {
    var lower = {};
    var keys = [];
    if (raw) {
      for (var k in raw) {
        if (!Object.prototype.hasOwnProperty.call(raw, k)) continue;
        lower[String(k).toLowerCase()] = raw[k];
        keys.push(k);
      }
    }
    return {
      get: function (name) {
        var v = lower[String(name).toLowerCase()];
        return v === undefined ? null : v;
      },
      has: function (name) { return lower[String(name).toLowerCase()] !== undefined; },
      forEach: function (fn) { keys.forEach(function (k) { fn(raw[k], k); }); },
      entries: function () { return keys.map(function (k) { return [k, raw[k]]; })[Symbol.iterator](); },
      raw: raw || {}
    };
  }

  function makeResponse(raw) {
    if (raw.error) {
      var err = new Error(raw.error);
      err.code = raw.error;
      throw err;
    }
    var bytes = b64decode(raw.base64 || '');
    return {
      status: raw.status,
      statusText: raw.statusText,
      ok: !!raw.ok,
      url: raw.url,
      redirected: false,
      headers: makeHeaders(raw.headers),
      bytes: function () { return Promise.resolve(bytes); },
      arrayBuffer: function () { return Promise.resolve(bytes); },
      text: function () { return Promise.resolve(latin1ToUtf8(bytes)); },
      json: function () { return Promise.resolve(JSON.parse(latin1ToUtf8(bytes))); }
    };
  }

  var coda = {
    version: native('appVersion'),
    plugin: { id: __pluginId, version: __pluginVersion },

    sources: {
      register: function (def) {
        registry[def.id] = def;
        return { id: def.id, changed: function () {} };
      },
      error: function (code, message, details) {
        var e = new Error(message || code);
        e.code = code;
        e.details = details;
        return e;
      }
    },

    net: {
      fetch: function (url, init) {
        init = init || {};
        var query = init.query;
        if (query) {
          var qs = [];
          for (var k in query) qs.push(encodeURIComponent(k) + '=' + encodeURIComponent(query[k]));
          url += (url.indexOf('?') < 0 ? '?' : '&') + qs.join('&');
        }
        var body = init.body;
        if (init.json !== undefined) { body = JSON.stringify(init.json); init.headers = init.headers || {}; init.headers['content-type'] = 'application/json'; }
        if (init.form !== undefined) {
          var fs = [];
          for (var f in init.form) fs.push(encodeURIComponent(f) + '=' + encodeURIComponent(init.form[f]));
          body = fs.join('&');
          init.headers = init.headers || {};
          init.headers['content-type'] = 'application/x-www-form-urlencoded';
        }
        var raw = native('httpFetch', JSON.stringify({
          method: init.method || 'GET',
          url: url,
          headers: init.headers || {},
          body: typeof body === 'string' ? body : ''
        }));
        return Promise.resolve(makeResponse(JSON.parse(raw)));
      },
      cookies: {
        list: function (domain) {
          try { return JSON.parse(native('cookiesList', String(domain || ''))); } catch (e) { return []; }
        },
        get: function (name, domain) {
          try {
            var raw = native('cookiesGet', String(name), String(domain || ''));
            return raw ? JSON.parse(raw) : null;
          } catch (e) { return null; }
        },
        set: function (cookie) { native('cookiesSet', JSON.stringify(cookie || {})); },
        remove: function (name, domain) {
          native('cookiesRemove', String(name || ''), String(domain || ''));
        },
        clear: function () { native('cookiesClear'); }
      },
      multipart: function () { throw new Error('multipart not implemented in P0'); },
      upload: function () { throw new Error('upload not implemented in P0'); }
    },

    crypto: {
      md5: function (data) { return native('hash', 'md5', data); },
      sha1: function (data) { return native('hash', 'sha1', data); },
      sha256: function (data) { return native('hash', 'sha256', data); },
      sha512: function (data) { return native('hash', 'sha512', data); },
      hash: function (alg, data) { return native('hash', alg, data); },
      hmac: function (alg, key, data) { return native('hmac', alg, key, data); },
      aes: {
        decrypt: function (data, key, opts) {
          opts = opts || {};
          var out = native('aesDecrypt', latin1(data), latin1(key),
            opts.mode || 'cbc', opts.iv ? latin1(opts.iv) : '');
          return encodeOut(out, opts.output);
        },
        encrypt: function (data, key, opts) {
          opts = opts || {};
          var padded = opts.padding === false || opts.padding === 'none' ? false : true;
          // 原生只返回原始字节，编码统一在这层做（避免二次 base64）
          var raw = native('aesEncrypt', latin1(data), latin1(key),
            opts.mode || 'cbc', opts.iv ? latin1(opts.iv) : '', padded, 'bytes');
          return encodeOut(raw, opts.output);
        }
      },
      rsa: {
        encrypt: function (data, publicKey, opts) {
          opts = opts || {};
          var raw = native('rsaEncrypt', latin1(data), String(publicKey), opts.padding || 'pkcs1');
          return encodeOut(raw, opts.output);
        }
      },
      des: {
        encrypt: function (data, key, opts) { return desCrypt(data, key, opts, true, false); },
        decrypt: function (data, key, opts) { return desCrypt(data, key, opts, false, false); }
      },
      tripleDes: {
        encrypt: function (data, key, opts) { return desCrypt(data, key, opts, true, true); },
        decrypt: function (data, key, opts) { return desCrypt(data, key, opts, false, true); }
      },
      randomBytes: function (n) {
        var s = '', i;
        for (i = 0; i < n; i++) s += String.fromCharCode(Math.floor(Math.random() * 256));
        return s;
      },
      uuid: function () {
        return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, function (c) {
          var r = Math.random() * 16 | 0;
          return (c === 'x' ? r : (r & 3 | 8)).toString(16);
        });
      }
    },

    codec: {
      utf8: {
        encode: function (text) { return utf8ToLatin1(text); },
        decode: function (bytes) { return latin1ToUtf8(bytes); }
      },
      base64: {
        encode: function (bytes, options) {
          var out = b64encode(bytes);
          if (options && options.url) out = out.replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
          return out;
        },
        decode: function (text) { return b64decode(text.replace(/-/g, '+').replace(/_/g, '/')); }
      },
      hex: {
        encode: function (bytes) {
          var out = '', i;
          for (i = 0; i < bytes.length; i++) out += ('0' + (bytes.charCodeAt(i) & 255).toString(16)).slice(-2);
          return out;
        },
        decode: function (text) {
          var out = '', i;
          for (i = 0; i < text.length; i += 2) out += String.fromCharCode(parseInt(text.substr(i, 2), 16));
          return out;
        }
      },
      latin1: { encode: function (t) { return t; }, decode: function (b) { return b; } },
      concat: function () {
        var out = '';
        for (var i = 0; i < arguments.length; i++) out += arguments[i];
        return out;
      },
      zlib: {
        inflate: function (bytes) { return native('inflate', b64encode(bytes)); },
        deflate: function () { throw new Error('deflate not implemented in P0'); }
      },
      gzip: {
        decompress: function (bytes) { return native('inflate', b64encode(bytes)); },
        compress: function () { throw new Error('gzip.compress not implemented in P0'); }
      }
    },

    decrypt: {
      schemes: function () { return { audio: ['qmc', 'qishui'], lyrics: ['qrc', 'krc'] }; },
      lyrics: function (scheme, payload) { return native('decryptLyrics', scheme, payload); },
      lrcxTiming: function () { return function () { return null; }; }
    },

    storage: {
      get: function (key, fallback) {
        var raw = native('storageGet', key);
        if (raw === null || raw === undefined) return fallback === undefined ? null : fallback;
        try { return JSON.parse(raw); } catch (e) { return raw; }
      },
      set: function (key, value) { native('storageSet', key, JSON.stringify(value)); },
      remove: function (key) { native('storageRemove', key); },
      keys: function () {
        var raw = native('storageKeys');
        return raw ? String(raw).split(',') : [];
      }
    },

    secrets: {
      get: function (key) {
        var raw = native('secretsGet', key);
        return raw === null || raw === undefined ? null : raw;
      },
      set: function (key, value) { native('secretsSet', key, String(value)); },
      remove: function (key) { native('secretsRemove', key); },
      legacy: function (key) {
        // Coda 的旧版凭据迁移入口；这里直接读同名的 secrets。
        return native('secretsGet', key);
      }
    },

    files: {
      pick: function () { return Promise.resolve(null); },
      describe: function () { return Promise.reject(new Error('files not implemented in P0')); },
      read: function () { return Promise.reject(new Error('files not implemented in P0')); }
    },

    ui: {
      openWebSession: function (options) {
        options = options || {};
        var id = 'ui' + (++__uiSeq);
        return new Promise(function (resolve, reject) {
          __uiPending[id] = { resolve: resolve, reject: reject };
          try {
            native('openWebSession', id, JSON.stringify(options));
          } catch (e) {
            delete __uiPending[id];
            reject(e);
          }
        });
      },
      openPage: function () {
        return Promise.reject(new Error('该平台用后台网页会话登录（ui.openPage），安卓版暂未支持，换用别的音源登录即可'));
      },
      openExternal: function (url) { native('toast', 'openExternal: ' + url); return Promise.resolve(); },
      toast: function (text) { native('toast', String(text)); }
    },

    device: {
      platform: 'android',
      osVersion: 'android-' + native('appVersion'),
      appVersion: native('appVersion'),
      language: native('language'),
      deviceId: native('deviceId')
    },

    i18n: {
      language: function () { return native('language'); },
      text: function (key) { return key; }
    },

    log: {
      debug: function () { native('log', 'debug', Array.prototype.slice.call(arguments).join(' ')); },
      info: function () { native('log', 'info', Array.prototype.slice.call(arguments).join(' ')); },
      warn: function () { native('log', 'warn', Array.prototype.slice.call(arguments).join(' ')); },
      error: function () { native('log', 'error', Array.prototype.slice.call(arguments).join(' ')); }
    }
  };

  globalThis.coda = coda;

  function envelopeOk(value) {
    return JSON.stringify({ ok: true, value: JSON.stringify(value === undefined ? null : value) });
  }

  function envelopeErr(e) {
    var msg = (e && e.code ? e.code + ': ' : '') + (e && e.message ? e.message : String(e));
    return JSON.stringify({ ok: false, error: msg });
  }

  // Kotlin → JS 入口之一：执行一次能力调用，完成后回调 __native.callDone
  globalThis.__codaInvoke = function (callId, sourceId, capability, method, args) {
    var def = registry[sourceId];
    if (!def) { __native.callDone(callId, JSON.stringify({ ok: false, error: 'unknown-source:' + sourceId })); return; }
    var cap = def.capabilities && def.capabilities[capability];
    if (!cap || typeof cap[method] !== 'function') {
      __native.callDone(callId, JSON.stringify({ ok: false, error: 'missing-capability:' + capability + '.' + method }));
      return;
    }
    try {
      Promise.resolve(cap[method].apply(cap, args || [])).then(
        function (r) { __native.callDone(callId, envelopeOk(r)); },
        function (e) { __native.callDone(callId, envelopeErr(e)); }
      );
    } catch (e) {
      __native.callDone(callId, envelopeErr(e));
    }
  };

  // Kotlin → JS 入口之三：自述能力，宿主据此决定登录面板显示哪几种方式
  globalThis.__codaDescribe = function () {
    var out = {};
    for (var sid in registry) {
      var def = registry[sid];
      var caps = def.capabilities || {};
      for (var name in caps) {
        var members = [];
        for (var k in caps[name]) {
          if (typeof caps[name][k] === 'function') members.push(k);
        }
        out[name] = members;
      }
      if (Array.isArray(def.channels)) out['__channels'] = def.channels;
    }
    return JSON.stringify(out);
  };

  // Kotlin → JS 入口之二：页面加载完后调用插件 activate(coda)
  globalThis.__codaActivate = function () {
    try {
      var entry = (typeof module !== 'undefined' && module && module.exports) ? module.exports : globalThis;
      var fn = (entry && typeof entry.activate === 'function') ? entry.activate : globalThis.activate;
      if (typeof fn !== 'function') throw new Error('plugin has no activate()');
      Promise.resolve(fn.call(entry, coda)).then(
        function () { __native.callDone('activate', JSON.stringify({ ok: true, value: null })); },
        function (e) { __native.callDone('activate', envelopeErr(e)); }
      );
    } catch (e) {
      __native.callDone('activate', envelopeErr(e));
    }
  };
})();
