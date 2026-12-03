package com.diadiet.auth;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 登录服务：口令摘要校验 → 首次绑定验证器 → 动态口令校验 → 签发会话。
 * <p>
 * 三重校验的<b>顺序</b>是有意的：先验口令，再决定要不要发密钥，
 * 最后才验动态口令。这样"这个账号有没有绑定验证器"这件事本身
 * 不会在没通过口令校验时泄露出去。
 */
@Service
public class AuthService {

    private static final int MAX_FAILS = 5;
    private static final Duration LOCK = Duration.ofSeconds(60);
    private static final Duration SESSION_TTL = Duration.ofHours(8);

    private final AppUserRepository users;
    private final UserSessionRepository sessions;
    private final org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder encoder =
            new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12);
    private final SecureRandom random = new SecureRandom();

    public AuthService(AppUserRepository users, UserSessionRepository sessions) {
        this.users = users;
        this.sessions = sessions;
    }

    /** 登录结果：要么发令牌，要么要求先把验证器绑上（enrollSecret 非空）。 */
    public record LoginResult(String token, String role, String name, String account,
                              String enrollSecret, String enrollUri) {
        public boolean needsEnroll() {
            return enrollSecret != null;
        }
    }

    @Transactional
    public LoginResult login(String account, String password, String otp, String userAgent) {
        String acc = account == null ? "" : account.trim();
        if (acc.isEmpty() || password == null || password.isEmpty()) {
            throw new AuthException(400, "missing_field", "账号与密码都要填");
        }

        AppUser user = users.findByAccount(acc)
                /* 账号不存在与口令错误返回同一句话：别把账号是否存在告诉未知访客 */
                .orElseThrow(() -> new AuthException(401, "bad_credentials", "账号或密码不正确"));

        Instant now = Instant.now();
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) {
            long left = Duration.between(now, user.getLockedUntil()).toSeconds() + 1;
            throw new AuthException(429, "locked", "密码连错 5 次，锁定中，请 " + left + " 秒后再试");
        }

        if (!encoder.matches(password, user.getPasswordHash())) {
            int fails = user.getFailedCount() + 1;
            user.setFailedCount(fails);
            if (fails >= MAX_FAILS) {
                user.setLockedUntil(now.plus(LOCK));
                user.setFailedCount(0);
            }
            users.save(user);
            String hint = fails >= MAX_FAILS ? "，已锁定 60 秒" : "，还可尝试 " + (MAX_FAILS - fails) + " 次";
            throw new AuthException(401, "bad_credentials", "账号或密码不正确" + hint);
        }

        /* 口令对了，才谈密钥 */
        if (user.getTotpSecret() == null || user.getTotpSecret().isBlank()) {
            String secret = Totp.randomSecret();
            user.setTotpSecret(secret);
            user.setFailedCount(0);
            users.save(user);
            return new LoginResult(null, user.getRole(), user.getDisplayName(), user.getAccount(),
                    secret, Totp.otpauthUri(secret, user.getAccount(), "DiaDiet AI"));
        }

        if (otp == null || otp.isBlank()) {
            throw new AuthException(401, "otp_required", "请输入验证器里的 6 位动态口令");
        }
        if (!Totp.verify(user.getTotpSecret(), otp, now.toEpochMilli())) {
            throw new AuthException(401, "otp_invalid", "动态口令不正确或已过期（30 秒一变）");
        }

        user.setFailedCount(0);
        user.setLastLoginAt(now);
        users.save(user);

        sessions.deleteByExpiresAtBefore(now);
        String token = newToken();
        sessions.save(new UserSession(hash(token), user.getId(), user.getRole(),
                now.plus(SESSION_TTL), trim(userAgent)));

        return new LoginResult(token, user.getRole(), user.getDisplayName(), user.getAccount(), null, null);
    }

    @Transactional(readOnly = true)
    public AppUser requireUser(String token) {
        if (token == null || token.isBlank()) {
            throw new AuthException(401, "no_session", "未登录");
        }
        UserSession s = sessions.findByTokenHash(hash(token))
                .orElseThrow(() -> new AuthException(401, "no_session", "会话不存在或已退出"));
        if (s.getExpiresAt().isBefore(Instant.now())) {
            throw new AuthException(401, "session_expired", "会话已过期，请重新登录");
        }
        return users.findById(s.getUserId())
                .orElseThrow(() -> new AuthException(401, "no_session", "账号已不存在"));
    }

    @Transactional
    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        sessions.findByTokenHash(hash(token)).ifPresent(sessions::delete);
    }

    /** 重置验证器：旧条目作废，返回新密钥（只此一次，之后只存服务端）。 */
    @Transactional
    public LoginResult resetTotp(String token) {
        AppUser user = requireUser(token);
        String secret = Totp.randomSecret();
        user.setTotpSecret(secret);
        users.save(user);
        /* 换密钥等于换了凭据，旧会话全部作废 */
        sessions.deleteByUserId(user.getId());
        return new LoginResult(null, user.getRole(), user.getDisplayName(), user.getAccount(),
                secret, Totp.otpauthUri(secret, user.getAccount(), "DiaDiet AI"));
    }

    /** 登录页直接显示用的口令：仅在账号开着 demoVisible 时给。 */
    public record DemoCode(String account, String secret, String code, long remaining) {
    }

    @Transactional(readOnly = true)
    public DemoCode demoCode(String account) {
        String acc = account == null || account.isBlank() ? "admin" : account.trim();
        AppUser user = users.findByAccount(acc)
                .orElseThrow(() -> new AuthException(404, "not_found", "账号不存在"));
        if (!user.isDemoVisible() || user.getTotpSecret() == null) {
            /* 没开演示开关（或还没绑定验证器）：口令不对外显示 */
            throw new AuthException(403, "code_hidden", "该账号的动态口令不对外显示");
        }
        long epochMs = System.currentTimeMillis();
        long remaining = 30 - (epochMs / 1000L) % 30;
        return new DemoCode(user.getAccount(), user.getTotpSecret(),
                Totp.generate(user.getTotpSecret(), epochMs), remaining);
    }

    /** 明文与库里的摘要是否匹配（种子器用它判断口令要不要更新）。 */
    public boolean matches(String raw, String hash) {
        return raw != null && hash != null && encoder.matches(raw, hash);
    }

    public String encode(String raw) {
        return encoder.encode(raw);
    }

    private String newToken() {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    public static String hash(String token) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String trim(String ua) {
        if (ua == null) {
            return null;
        }
        return ua.length() > 200 ? ua.substring(0, 200) : ua;
    }
}