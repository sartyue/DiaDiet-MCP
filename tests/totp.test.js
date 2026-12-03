/* RFC 6238 官方测试向量 + 与 RFC 4648 的 Base32 交叉验证。
   这一组数不是我自己算的：附录 B 里 SHA1 那一列就是答案表，
   对得上才说明这不是"看起来像动态码"。 */
const test = require("node:test");
const assert = require("node:assert");
require("../deploy_full/assets/totp.js");

const TOTP = globalThis.TOTP;

/* RFC 6238 附录 B：种子是 ASCII "12345678901234567890" */
const SEED_ASCII = Array.from("12345678901234567890").map((c) => c.charCodeAt(0));
const SECRET = TOTP.base32Encode(new Uint8Array(SEED_ASCII));

test("Base32：种子编码与 RFC 4648 一致", () => {
  assert.strictEqual(SECRET, "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
});

test("Base32：解码回来是原始 20 字节", () => {
  const back = TOTP.base32Decode(SECRET);
  assert.strictEqual(back.length, 20);
  assert.deepStrictEqual(Array.from(back), SEED_ASCII);
});

test("Base32：容忍小写、空格与分组连字符", () => {
  const messy = "gezd gnbv-gy3t qojq gezd gnbv gy3t qojq";
  assert.strictEqual(TOTP.base32Encode(TOTP.base32Decode(messy)), SECRET);
});

test("SHA-1：abc 的官方摘要", () => {
  const abc = Array.from("abc").map((c) => c.charCodeAt(0));
  const hex = Array.from(TOTP.sha1(new Uint8Array(abc)))
    .map((b) => b.toString(16).padStart(2, "0")).join("");
  assert.strictEqual(hex, "a9993e364706816aba3e25717850c26c9cd0d89d");
});

test("HMAC-SHA1：RFC 2202 用例 2", () => {
  const key = Array.from("Jefe").map((c) => c.charCodeAt(0));
  const msg = Array.from("what do ya want for nothing?").map((c) => c.charCodeAt(0));
  const hex = Array.from(TOTP.hmacSha1(new Uint8Array(key), new Uint8Array(msg)))
    .map((b) => b.toString(16).padStart(2, "0")).join("");
  assert.strictEqual(hex, "effcdf6ae5eb2fa2d27416d5f184df9c259a7c79");
});

test("TOTP：RFC 6238 附录 B 六组向量（SHA-1, 8 位）", () => {
  const vectors = [
    [59, "94287082"],
    [1111111109, "07081804"],
    [1111111111, "14050471"],
    [1234567890, "89005924"],
    [2000000000, "69279037"],
    [20000000000, "65353130"],
  ];
  for (const [seconds, expected] of vectors) {
    assert.strictEqual(
      TOTP.totp(SECRET, { digits: 8, now: seconds * 1000 }),
      expected,
      "T=" + seconds
    );
  }
});

test("TOTP：同一向量取 6 位时是 8 位的后六位", () => {
  assert.strictEqual(TOTP.totp(SECRET, { digits: 6, now: 59000 }), "287082");
  assert.strictEqual(TOTP.totp(SECRET, { digits: 6, now: 1111111109 * 1000 }), "081804");
});

test("verify：当前窗口通过，前后一格也通过（容差）", () => {
  /* 用"格首"当基准，避免测试自己踩在窗口边界上误判 */
  const step = 30000;
  const start = Math.floor(1700000000000 / step) * step;
  const code = TOTP.totp(SECRET, { now: start + 5000 });

  assert.ok(TOTP.verify(SECRET, code, { now: start + 5000 }), "格内应通过");
  assert.ok(TOTP.verify(SECRET, code, { now: start + 29000 }), "同一格末尾应通过");
  assert.ok(TOTP.verify(SECRET, code, { now: start + 31000 }), "下一格（d=-1）应在容差内");
  assert.ok(TOTP.verify(SECRET, code, { now: start - 1000 }), "上一格（d=+1）应在容差内");
  assert.ok(!TOTP.verify(SECRET, code, { now: start + 61000 }), "隔两格必须失败");
  assert.ok(!TOTP.verify(SECRET, code, { now: start - 31000 }), "往前隔两格也必须失败");
});

test("verify：错误口令、空值、非数字都拒绝", () => {
  const now = 1700000000000;
  assert.ok(!TOTP.verify(SECRET, "000000", { now }));
  assert.ok(!TOTP.verify(SECRET, "", { now }));
  assert.ok(!TOTP.verify(SECRET, "abcdef", { now }));
  assert.ok(!TOTP.verify(SECRET, null, { now }));
});

test("remaining：30 秒制倒计时在 1..30 之间", () => {
  for (const t of [0, 1, 15000, 29999, 30000, 59999, 1700000000123]) {
    const left = TOTP.remaining({ now: t });
    assert.ok(left >= 1 && left <= 30, "t=" + t + " 得到 " + left);
  }
  assert.strictEqual(TOTP.remaining({ now: 0 }), 30);
  assert.strictEqual(TOTP.remaining({ now: 29000 }), 1);
});

test("otpauthUri：参数符合 Key Uri Format", () => {
  const uri = TOTP.otpauthUri(SECRET, "admin", "DiaDiet AI");
  assert.match(uri, /^otpauth:\/\/totp\/DiaDiet%20AI%3Aadmin\?/);
  assert.match(uri, /secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ/);
  assert.match(uri, /algorithm=SHA1/);
  assert.match(uri, /digits=6/);
  assert.match(uri, /period=30/);
});

test("randomSecret：默认 20 字节 → 32 位 Base32，且两次不同", () => {
  const a = TOTP.randomSecret();
  const b = TOTP.randomSecret();
  assert.strictEqual(a.length, 32);
  assert.match(a, /^[A-Z2-7]{32}$/);
  assert.notStrictEqual(a, b);
  assert.strictEqual(TOTP.base32Decode(a).length, 20);
});