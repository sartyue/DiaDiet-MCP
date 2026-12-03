package com.diadiet.auth;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * TOTP（RFC 6238）：服务端实现，与前端 assets/totp.js 逐位一致。
 * <p>
 * 为什么自己写而不是引三方库：算法只有 Base32 + HMAC-SHA1 + 动态截断三段，
 * JDK 全都有；自己写就能拿 RFC 附录 B 的六组向量当单测（见 TotpTest），
 * 也能保证与前端那份纯 JS 实现不产生"两个标准"。
 */
public final class Totp {

    private static final String B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final int[] POW10 = {1, 10, 100, 1_000, 10_000, 100_000, 1_000_000,
            10_000_000, 100_000_000, 1_000_000_000};
    private static final SecureRandom RND = new SecureRandom();

    private Totp() {
    }

    /** 20 字节随机密钥 → 32 位 Base32（验证器 App 认的格式）。 */
    public static String randomSecret() {
        byte[] raw = new byte[20];
        RND.nextBytes(raw);
        return encode(raw);
    }

    public static String encode(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        int bits = 0;
        int value = 0;
        for (byte b : bytes) {
            value = (value << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                sb.append(B32.charAt((value >>> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        if (bits > 0) {
            sb.append(B32.charAt((value << (5 - bits)) & 31));
        }
        return sb.toString();
    }

    public static byte[] decode(String secret) {
        String clean = secret == null ? "" : secret.toUpperCase(Locale.ROOT).replaceAll("[^A-Z2-7]", "");
        byte[] out = new byte[clean.length() * 5 / 8];
        int bits = 0;
        int value = 0;
        int idx = 0;
        for (int i = 0; i < clean.length(); i++) {
            int v = B32.indexOf(clean.charAt(i));
            if (v < 0) {
                continue;
            }
            value = (value << 5) | v;
            bits += 5;
            if (bits >= 8) {
                out[idx++] = (byte) ((value >>> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return out;
    }

    /** 默认 6 位、30 秒一格。 */
    public static String generate(String secret, long epochMs) {
        return generate(secret, epochMs, 30, 6);
    }

    public static String generate(String secret, long epochMs, int step, int digits) {
        long counter = Math.floorDiv(epochMs / 1000L, step);
        byte[] key = decode(secret);
        if (key.length == 0) {
            throw new IllegalArgumentException("TOTP 密钥为空");
        }
        byte[] msg = new byte[8];
        long c = counter;
        for (int i = 7; i >= 0; i--) {
            msg[i] = (byte) (c & 0xff);
            c >>>= 8;
        }
        byte[] hash = hmacSha1(key, msg);
        int offset = hash[hash.length - 1] & 0x0f;
        int bin = ((hash[offset] & 0x7f) << 24)
                | ((hash[offset + 1] & 0xff) << 16)
                | ((hash[offset + 2] & 0xff) << 8)
                | (hash[offset + 3] & 0xff);
        int code = bin % POW10[digits];
        StringBuilder sb = new StringBuilder(Integer.toString(code));
        while (sb.length() < digits) {
            sb.insert(0, '0');
        }
        return sb.toString();
    }

    /** 容差 ±window 格（默认 ±1 格 = ±30 秒），手机与服务器时钟不必严丝合缝。 */
    public static boolean verify(String secret, String input, long epochMs) {
        return verify(secret, input, epochMs, 30, 6, 1);
    }

    public static boolean verify(String secret, String input, long epochMs, int step, int digits, int window) {
        if (input == null) {
            return false;
        }
        String code = input.replaceAll("\\s+", "");
        if (!code.matches("\\d{" + digits + "}")) {
            return false;
        }
        for (int d = -window; d <= window; d++) {
            if (generate(secret, epochMs + (long) d * step * 1000L, step, digits).equals(code)) {
                return true;
            }
        }
        return false;
    }

    /** 标准 otpauth:// 链接；前端把它当二维码内容用，也能直接手抄密钥。 */
    public static String otpauthUri(String secret, String account, String issuer) {
        String iss = issuer == null || issuer.isBlank() ? "DiaDiet AI" : issuer;
        String label = urlEncode(iss + ":" + account);
        return "otpauth://totp/" + label
                + "?secret=" + urlEncode(secret)
                + "&issuer=" + urlEncode(iss)
                + "&algorithm=SHA1&digits=6&period=30";
    }

    private static String urlEncode(String v) {
        return java.net.URLEncoder.encode(v, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static byte[] hmacSha1(byte[] key, byte[] msg) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            return mac.doFinal(msg);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA1 不可用", e);
        }
    }
}