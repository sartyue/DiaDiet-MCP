/* ==================================================================
   TOTP（RFC 6238）· 纯 JS 实现，零依赖、可离线
   ------------------------------------------------------------------
   为什么不用 WebCrypto：file:// 打开时 crypto.subtle 不可用
   （非安全上下文），而本项目的部署形态就是"双击 index.html 也能跑"。
   所以 SHA-1 / HMAC / Base32 全部自带，浏览器与 Node 结果一致。

   暴露：globalThis.TOTP = { base32Encode, base32Decode, totp, verify,
                            remaining, otpauthUri, randomSecret }
   ================================================================== */
(function (root) {
  "use strict";

  const B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

  /* ---------- Base32（Authenticator 只认这个，多了/少了空格都解不开） ---------- */
  function base32Encode(bytes) {
    let bits = 0, value = 0, out = "";
    for (let i = 0; i < bytes.length; i++) {
      value = (value << 8) | (bytes[i] & 0xff);
      bits += 8;
      while (bits >= 5) {
        out += B32[(value >>> (bits - 5)) & 31];
        bits -= 5;
      }
    }
    if (bits > 0) out += B32[(value << (5 - bits)) & 31];
    return out;
  }

  function base32Decode(str) {
    const clean = String(str == null ? "" : str).toUpperCase().replace(/[^A-Z2-7]/g, "");
    let bits = 0, value = 0;
    const out = [];
    for (let i = 0; i < clean.length; i++) {
      const idx = B32.indexOf(clean[i]);
      if (idx < 0) continue;
      value = (value << 5) | idx;
      bits += 5;
      if (bits >= 8) {
        out.push((value >>> (bits - 8)) & 0xff);
        bits -= 8;
      }
    }
    return new Uint8Array(out);
  }

  /* ---------- SHA-1（FIPS 180-4，只给 HMAC 用） ---------- */
  function sha1(bytes) {
    const ml = bytes.length * 8;
    const total = (((bytes.length + 9) + 63) >> 6) << 6;
    const buf = new Uint8Array(total);
    buf.set(bytes);
    buf[bytes.length] = 0x80;
    const dv = new DataView(buf.buffer);
    dv.setUint32(total - 8, Math.floor(ml / 0x100000000), false);
    dv.setUint32(total - 4, ml >>> 0, false);

    let h0 = 0x67452301, h1 = 0xefcdab89, h2 = 0x98badcfe, h3 = 0x10325476, h4 = 0xc3d2e1f0;
    const w = new Uint32Array(80);

    for (let off = 0; off < total; off += 64) {
      for (let j = 0; j < 16; j++) w[j] = dv.getUint32(off + j * 4, false);
      for (let j = 16; j < 80; j++) {
        const n = w[j - 3] ^ w[j - 8] ^ w[j - 14] ^ w[j - 16];
        w[j] = ((n << 1) | (n >>> 31)) >>> 0;
      }
      let a = h0, b = h1, c = h2, d = h3, e = h4;
      for (let j = 0; j < 80; j++) {
        let f, k;
        if (j < 20) { f = (b & c) | (~b & d); k = 0x5a827999; }
        else if (j < 40) { f = b ^ c ^ d; k = 0x6ed9eba1; }
        else if (j < 60) { f = (b & c) | (b & d) | (c & d); k = 0x8f1bbcdc; }
        else { f = b ^ c ^ d; k = 0xca62c1d6; }
        const tmp = ((((a << 5) | (a >>> 27)) >>> 0) + (f >>> 0) + e + k + w[j]) >>> 0;
        e = d; d = c; c = ((b << 30) | (b >>> 2)) >>> 0; b = a; a = tmp;
      }
      h0 = (h0 + a) >>> 0; h1 = (h1 + b) >>> 0; h2 = (h2 + c) >>> 0;
      h3 = (h3 + d) >>> 0; h4 = (h4 + e) >>> 0;
    }

    const out = new Uint8Array(20);
    const odv = new DataView(out.buffer);
    odv.setUint32(0, h0, false); odv.setUint32(4, h1, false);
    odv.setUint32(8, h2, false); odv.setUint32(12, h3, false);
    odv.setUint32(16, h4, false);
    return out;
  }

  /* ---------- HMAC-SHA1（RFC 2104） ---------- */
  function hmacSha1(key, msg) {
    const block = 64;
    let k = key;
    if (k.length > block) k = sha1(k);
    const ipad = new Uint8Array(block);
    const opad = new Uint8Array(block);
    for (let i = 0; i < block; i++) {
      const kb = i < k.length ? k[i] : 0;
      ipad[i] = kb ^ 0x36;
      opad[i] = kb ^ 0x5c;
    }
    const inner = sha1(concat(ipad, msg));
    return sha1(concat(opad, inner));
  }

  function concat(a, b) {
    const out = new Uint8Array(a.length + b.length);
    out.set(a, 0);
    out.set(b, a.length);
    return out;
  }

  /* ---------- TOTP（RFC 6238：HMAC 后取动态截断，模 10^digits） ---------- */
  function totp(secret, opts) {
    const o = opts || {};
    const step = o.step || 30;
    const digits = o.digits || 6;
    const nowMs = o.now === undefined ? Date.now() : o.now;
    const counter = Math.floor(nowMs / 1000 / step);

    const msg = new Uint8Array(8);
    let c = counter;
    for (let i = 7; i >= 0; i--) {
      msg[i] = c % 256;
      c = Math.floor(c / 256);
    }

    const h = hmacSha1(base32Decode(secret), msg);
    const off = h[h.length - 1] & 0x0f;
    const bin = (h[off] & 0x7f) * 0x1000000 + (h[off + 1] << 16) + (h[off + 2] << 8) + h[off + 3];
    const code = String(bin % Math.pow(10, digits));
    return code.length >= digits ? code : ("0".repeat(digits - code.length) + code);
  }

  /* 容差窗口：手机与电脑的时钟不会刚好对齐，前后各留一格（默认 ±1 = ±30s） */
  function verify(secret, input, opts) {
    const o = opts || {};
    const step = o.step || 30;
    const digits = o.digits || 6;
    const win = o.window === undefined ? 1 : o.window;
    const code = String(input == null ? "" : input).replace(/\s+/g, "");
    if (!/^\d+$/.test(code)) return false;
    const nowMs = o.now === undefined ? Date.now() : o.now;
    for (let d = -win; d <= win; d++) {
      if (totp(secret, { step: step, digits: digits, now: nowMs + d * step * 1000 }) === code) return true;
    }
    return false;
  }

  /* 当前口令还剩几秒（给倒计时用；不参与校验） */
  function remaining(opts) {
    const o = opts || {};
    const step = o.step || 30;
    const nowMs = o.now === undefined ? Date.now() : o.now;
    return step - (Math.floor(nowMs / 1000) % step);
  }

  /* 标准 otpauth:// 链接：Authenticator 认这一套，QR 码也是它 */
  function otpauthUri(secret, account, issuer) {
    const iss = issuer || "DiaDiet AI";
    const label = encodeURIComponent(iss + ":" + (account || "admin"));
    const q = "secret=" + encodeURIComponent(secret) +
      "&issuer=" + encodeURIComponent(iss) +
      "&algorithm=SHA1&digits=6&period=30";
    return "otpauth://totp/" + label + "?" + q;
  }

  function randomSecret(bytes) {
    const n = bytes || 20;
    const out = new Uint8Array(n);
    const c = root.crypto;
    if (c && typeof c.getRandomValues === "function") {
      c.getRandomValues(out);
    } else {
      for (let i = 0; i < n; i++) out[i] = Math.floor(Math.random() * 256);
    }
    return base32Encode(out);
  }

  root.TOTP = {
    base32Encode: base32Encode,
    base32Decode: base32Decode,
    sha1: sha1,
    hmacSha1: hmacSha1,
    totp: totp,
    verify: verify,
    remaining: remaining,
    otpauthUri: otpauthUri,
    randomSecret: randomSecret,
  };
})(typeof globalThis !== "undefined" ? globalThis : this);