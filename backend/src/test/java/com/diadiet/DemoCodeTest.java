package com.diadiet.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 演示可见开关：登录页要"直接看到动态码"，但这件事必须是一个显式开关，
 * 而且要能被关掉（关掉后密钥只服务端知道）。
 */
@SpringBootTest
@Transactional
class DemoCodeTest {

    private static final String ACC = "demo-user";
    private static final String PASS = "demo-pass-123";

    @Autowired
    AuthService service;

    @Autowired
    AppUserRepository users;

    private AppUser user;

    @BeforeEach
    void setUp() {
        users.findByAccount(ACC).ifPresent(users::delete);
        user = users.save(new AppUser(ACC, "演示员", "ADMIN", service.encode(PASS)));
    }

    @Test
    @DisplayName("开关打开：返回密钥与当前口令，且口令确实每隔一格就换")
    void visibleReturnsCode() {
        user.setTotpSecret("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
        user.setDemoVisible(true);
        users.save(user);

        AuthService.DemoCode c = service.demoCode(ACC);
        assertEquals(ACC, c.account());
        assertEquals(Totp.generate(c.secret(), System.currentTimeMillis()), c.code());
        assertEquals(6, c.code().length());
        assertTrue(c.remaining() >= 1 && c.remaining() <= 30, "剩余秒数应在 1..30");
    }

    @Test
    @DisplayName("开关关闭：403，口令不外泄")
    void hiddenByDefault() {
        user.setTotpSecret("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
        user.setDemoVisible(false);
        users.save(user);

        AuthException e = assertThrows(AuthException.class, () -> service.demoCode(ACC));
        assertEquals(403, e.getStatus());
        assertEquals("code_hidden", e.getCode());
    }

    @Test
    @DisplayName("还没绑定验证器：同样不给口令")
    void notBoundYet() {
        user.setDemoVisible(true);
        users.save(user);
        assertThrows(AuthException.class, () -> service.demoCode(ACC));
    }

    @Test
    @DisplayName("账号不存在：404")
    void unknownAccount() {
        AuthException e = assertThrows(AuthException.class, () -> service.demoCode("nobody-here"));
        assertEquals(404, e.getStatus());
    }

    @Test
    @DisplayName("默认账号 admin 开着演示开关，绑定后能直接拿到口令")
    void seededAdminVisible() {
        AppUser admin = users.findByAccount("admin").orElseThrow();
        assertTrue(admin.isDemoVisible(), "种子账号应开着演示开关");
        /* 测试库是全新的：admin 还没登录过、也就没有密钥，这里手动绑一把 */
        admin.setTotpSecret(Totp.randomSecret());
        users.save(admin);
        AuthService.DemoCode c = service.demoCode("admin");
        assertTrue(c.code().matches("\\d{6}"));
        assertEquals(Totp.generate(admin.getTotpSecret(), System.currentTimeMillis()), c.code());
        assertNotNull(c.secret());
    }
}