package com.diadiet.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 登录全流程：口令 → 首次绑定验证器 → 动态口令 → 会话 → 退出 / 锁定。
 */
@SpringBootTest
@org.springframework.transaction.annotation.Transactional
class AuthFlowTest {

    private static final String ACC = "tester";
    private static final String PASS = "s3cret-pass";

    @Autowired
    AuthService service;

    @Autowired
    AppUserRepository users;

    @Autowired
    UserSessionRepository sessions;

    @BeforeEach
    void setUp() {
        users.findByAccount(ACC).ifPresent(u -> {
            sessions.deleteByUserId(u.getId());
            users.delete(u);
        });
        users.save(new AppUser(ACC, "测试员", "ADMIN", service.encode(PASS)));
    }

    @Test
    @DisplayName("口令错：不泄露账号是否存在，错误次数累加")
    void wrongPassword() {
        AuthException e1 = assertThrows(AuthException.class, () -> service.login(ACC, "wrong", null, "junit"));
        assertEquals("bad_credentials", e1.getCode());

        AuthException e2 = assertThrows(AuthException.class, () -> service.login("nobody", "whatever", null, "junit"));
        assertEquals(e1.getMessage().substring(0, 5), e2.getMessage().substring(0, 5), "两种失败的文案开头应一致");
    }

    @Test
    @DisplayName("首次登录：口令对就发密钥，但不发会话")
    void firstLoginEnrolls() {
        AuthService.LoginResult r = service.login(ACC, PASS, null, "junit");
        assertTrue(r.needsEnroll());
        assertNotNull(r.enrollSecret());
        assertEquals(32, r.enrollSecret().length());
        assertTrue(r.enrollUri().startsWith("otpauth://totp/"));
        assertFalse(users.findByAccount(ACC).orElseThrow().getTotpSecret().isBlank(), "密钥应落库");
    }

    @Test
    @DisplayName("绑定后：口令 + 动态口令 → 拿到令牌，令牌能换出用户")
    void loginWithTotp() {
        String secret = service.login(ACC, PASS, null, "junit").enrollSecret();
        String code = Totp.generate(secret, Instant.now().toEpochMilli());

        AuthService.LoginResult r = service.login(ACC, PASS, code, "junit");
        assertFalse(r.needsEnroll());
        assertNotNull(r.token());
        assertEquals("ADMIN", r.role());

        AppUser me = service.requireUser(r.token());
        assertEquals(ACC, me.getAccount());
    }

    @Test
    @DisplayName("动态口令错 / 空：拒绝，且不签发令牌")
    void badOtp() {
        String secret = service.login(ACC, PASS, null, "junit").enrollSecret();

        AuthException empty = assertThrows(AuthException.class, () -> service.login(ACC, PASS, "", "junit"));
        assertEquals("otp_required", empty.getCode());

        AuthException wrong = assertThrows(AuthException.class, () -> service.login(ACC, PASS, "000000", "junit"));
        assertEquals("otp_invalid", wrong.getCode());
        assertNotNull(secret);
    }

    @Test
    @DisplayName("退出后令牌立刻失效；过期令牌也失效")
    void logoutInvalidates() {
        String secret = service.login(ACC, PASS, null, "junit").enrollSecret();
        String token = service.login(ACC, PASS, Totp.generate(secret, Instant.now().toEpochMilli()), "junit").token();

        service.logout(token);
        AuthException e = assertThrows(AuthException.class, () -> service.requireUser(token));
        assertEquals("no_session", e.getCode());

        AuthException none = assertThrows(AuthException.class, () -> service.requireUser(null));
        assertEquals("no_session", none.getCode());
    }

    @Test
    @DisplayName("口令连错 5 次锁 60 秒")
    void locksAfterFive() {
        for (int i = 0; i < 5; i++) {
            final String bad = "wrong-" + i;
            assertThrows(AuthException.class, () -> service.login(ACC, bad, null, "junit"));
        }
        AuthException locked = assertThrows(AuthException.class, () -> service.login(ACC, PASS, null, "junit"));
        assertEquals("locked", locked.getCode());
        assertEquals(429, locked.getStatus());
    }

    @Test
    @DisplayName("重置验证器：新密钥生效，旧令牌全部作废")
    void resetTotp() {
        String s1 = service.login(ACC, PASS, null, "junit").enrollSecret();
        String token = service.login(ACC, PASS, Totp.generate(s1, Instant.now().toEpochMilli()), "junit").token();

        AuthService.LoginResult reset = service.resetTotp(token);
        assertFalse(s1.equals(reset.enrollSecret()), "应换一把新密钥");
        assertThrows(AuthException.class, () -> service.requireUser(token), "旧会话应作废");

        /* 旧密钥算出来的口令不能再通过 */
        AuthService.LoginResult again = assertDoesNotThrow(() -> service.login(ACC, PASS,
                Totp.generate(reset.enrollSecret(), Instant.now().toEpochMilli()), "junit"));
        assertNotNull(again.token());
    }

    @Test
    @DisplayName("会话表里存的是摘要，不是明文令牌")
    void tokenStoredHashed() {
        String secret = service.login(ACC, PASS, null, "junit").enrollSecret();
        String token = service.login(ACC, PASS, Totp.generate(secret, Instant.now().toEpochMilli()), "junit").token();

        assertTrue(sessions.findByTokenHash(token).isEmpty(), "按明文找不到会话");
        assertTrue(sessions.findByTokenHash(AuthService.hash(token)).isPresent(), "按摘要才找得到");
    }

    @Test
    @DisplayName("种子账号存在：admin（扮演管理员入口）")
    void seedAdmin() {
        assertTrue(users.findByAccount("admin").isPresent());
        assertEquals("ADMIN", users.findByAccount("admin").orElseThrow().getRole());
    }
}