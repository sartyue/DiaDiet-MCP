package com.diadiet.auth;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TOTP 的服务端实现必须对得上 RFC。
 * <p>
 * 前端 assets/totp.js 用的是同一组向量（tests/totp.test.js），
 * 两边都对齐 RFC 6238 附录 B，就等于两边互相对齐 —— 不需要再写"跨语言对拍"。
 */
class TotpTest {

    /** RFC 6238 附录 B 的种子：ASCII "12345678901234567890" 的 Base32。 */
    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    @DisplayName("Base32 种子与 RFC 4648 一致")
    void seedMatchesRfc4648() {
        byte[] raw = "12345678901234567890".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertEquals(SECRET, Totp.encode(raw));
        assertEquals(20, Totp.decode(SECRET).length);
    }

    @Test
    @DisplayName("RFC 6238 附录 B 六组向量（SHA-1, 8 位）")
    void rfcVectors() {
        long[][] vectors = {
                {59L, 94287082L},
                {1111111109L, 7081804L},
                {1111111111L, 14050471L},
                {1234567890L, 89005924L},
                {2000000000L, 69279037L},
                {20000000000L, 65353130L},
        };
        for (long[] v : vectors) {
            String code = Totp.generate(SECRET, v[0] * 1000L, 30, 8);
            assertEquals(String.format("%08d", v[1]), code, "T=" + v[0]);
        }
    }

    @Test
    @DisplayName("6 位口令就是 8 位向量的后六位")
    void sixDigits() {
        assertEquals("287082", Totp.generate(SECRET, 59_000L));
        assertEquals("081804", Totp.generate(SECRET, 1111111109_000L));
    }

    @Test
    @DisplayName("容差：同格 / 前后一格通过，隔两格拒绝")
    void window() {
        long start = 1_700_000_000_000L / 30_000L * 30_000L;
        String code = Totp.generate(SECRET, start + 5_000L);

        assertTrue(Totp.verify(SECRET, code, start + 5_000L), "格内");
        assertTrue(Totp.verify(SECRET, code, start + 29_000L), "同格末尾");
        assertTrue(Totp.verify(SECRET, code, start + 31_000L), "下一格");
        assertTrue(Totp.verify(SECRET, code, start - 1_000L), "上一格");
        assertFalse(Totp.verify(SECRET, code, start + 61_000L), "隔两格必须拒绝");
        assertFalse(Totp.verify(SECRET, code, start - 31_000L), "往前隔两格也必须拒绝");
    }

    @Test
    @DisplayName("非法输入不通过：空值、非数字、位数不对")
    void rejectsGarbage() {
        long now = 1_700_000_000_000L;
        assertFalse(Totp.verify(SECRET, null, now));
        assertFalse(Totp.verify(SECRET, "", now));
        assertFalse(Totp.verify(SECRET, "abcdef", now));
        assertFalse(Totp.verify(SECRET, "12345", now));
        assertFalse(Totp.verify(SECRET, "000000", now));
    }

    @Test
    @DisplayName("随机密钥：32 位 Base32，20 字节，两次不同")
    void randomSecret() {
        String a = Totp.randomSecret();
        String b = Totp.randomSecret();
        assertEquals(32, a.length());
        assertTrue(a.matches("[A-Z2-7]{32}"));
        assertEquals(20, Totp.decode(a).length);
        assertNotEquals(a, b);
    }

    @Test
    @DisplayName("otpauth:// 链接符合 Key Uri Format")
    void otpauth() {
        String uri = Totp.otpauthUri(SECRET, "admin", "DiaDiet AI");
        assertTrue(uri.startsWith("otpauth://totp/DiaDiet%20AI%3Aadmin?"), uri);
        assertTrue(uri.contains("secret=" + SECRET));
        assertTrue(uri.contains("algorithm=SHA1"));
        assertTrue(uri.contains("digits=6"));
        assertTrue(uri.contains("period=30"));
    }
}