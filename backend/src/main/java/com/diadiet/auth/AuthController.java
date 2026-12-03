package com.diadiet.auth;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 认证接口。令牌走 Authorization: Bearer，不用 Cookie ——
 * 项目要能双击 file:// 打开，跨站 Cookie 在这种场景下不可靠，
 * 而 Bearer 只依赖一个请求头，简单且行为可预期。
 */
@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = "*")
public class AuthController {

    private final AuthService service;

    public AuthController(AuthService service) {
        this.service = service;
    }

    public record LoginRequest(String account, String password, String otp) {
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody LoginRequest req,
                                                     @RequestHeader(value = "User-Agent", required = false) String ua) {
        AuthService.LoginResult r = service.login(req.account(), req.password(), req.otp(), ua);

        Map<String, Object> body = new LinkedHashMap<>();
        if (r.needsEnroll()) {
            /* 428：口令对、但还没绑验证器。把密钥交给前端一次，之后只有服务端知道。 */
            body.put("code", "totp_enroll");
            body.put("message", "首次登录：请把密钥添加到验证器，再用它的 6 位口令提交一次");
            body.put("secret", r.enrollSecret());
            body.put("otpauth_uri", r.enrollUri());
            body.put("account", r.account());
            return ResponseEntity.status(HttpStatus.PRECONDITION_REQUIRED).body(body);
        }

        body.put("token", r.token());
        body.put("role", r.role());
        body.put("name", r.name());
        body.put("account", r.account());
        return ResponseEntity.ok(body);
    }

    /**
     * 课程演示用：把当前动态口令（以及它的密钥）交给页面直接显示。
     * 只有 app_user.demo_visible = true 的账号可用，其余一律 403。
     */
    @GetMapping("/totp/code")
    public ResponseEntity<Map<String, Object>> code(@org.springframework.web.bind.annotation.RequestParam(value = "account", required = false) String account) {
        AuthService.DemoCode c = service.demoCode(account);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("account", c.account());
        body.put("secret", c.secret());
        body.put("code", c.code());
        body.put("remaining", c.remaining());
        return ResponseEntity.ok(body);
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(@RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser u = service.requireUser(token(auth));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("account", u.getAccount());
        body.put("name", u.getDisplayName());
        body.put("role", u.getRole());
        body.put("totp_bound", u.getTotpSecret() != null);
        return ResponseEntity.ok(body);
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(@RequestHeader(value = "Authorization", required = false) String auth) {
        service.logout(token(auth));
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/totp/reset")
    public ResponseEntity<Map<String, Object>> reset(@RequestHeader(value = "Authorization", required = false) String auth) {
        AuthService.LoginResult r = service.resetTotp(token(auth));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", "totp_reset");
        body.put("message", "已换新密钥，旧验证器条目作废，请重新添加");
        body.put("secret", r.enrollSecret());
        body.put("otpauth_uri", r.enrollUri());
        return ResponseEntity.ok(body);
    }

    private static String token(String header) {
        if (header == null) {
            return null;
        }
        String h = header.trim();
        return h.regionMatches(true, 0, "Bearer ", 0, 7) ? h.substring(7).trim() : h;
    }
}