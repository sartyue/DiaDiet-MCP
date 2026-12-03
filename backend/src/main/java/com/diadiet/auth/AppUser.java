package com.diadiet.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 账号表。
 * <p>
 * 边界刻意画在这里：<b>只存账号、口令摘要、TOTP 密钥、登录审计</b>，
 * 不存姓名以外的任何健康数据——档案仍然只活在前端 localStorage 里。
 * 健康数据一旦落库就要考虑加密、留存、删除权，那不是一个课程项目该扛的。
 */
@Entity
@Table(name = "app_user")
public class AppUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String account;

    @Column(name = "display_name", length = 64)
    private String displayName;

    /** ADMIN / USER —— 前端那两枚徽章只是显示，权限判断在服务端。 */
    @Column(nullable = false, length = 16)
    private String role;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    /** 首次密码校验通过后生成；为空表示还没绑定验证器。 */
    @Column(name = "totp_secret", length = 64)
    private String totpSecret;

    /**
     * 课程演示开关：为真时 {@code GET /api/auth/totp/code} 会把当前口令的密钥交给页面，
     * 让登录页可以直接把 6 位数字显示出来（旧的 246810 就是这个位置）。
     * 生产环境请设为 false —— 那样口令只存在于手机验证器里。
     */
    /* columnDefinition 里带 default：老库已经有行时，Hibernate 的
       "add column ... not null" 会直接失败（NULL not allowed），
       加上 default false 才能给存量行补值。 */
    @Column(name = "demo_visible", nullable = false, columnDefinition = "boolean default false")
    private boolean demoVisible = false;

    @Column(name = "failed_count", nullable = false)
    private int failedCount = 0;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    protected AppUser() {
    }

    public AppUser(String account, String displayName, String role, String passwordHash) {
        this.account = account;
        this.displayName = displayName;
        this.role = role;
        this.passwordHash = passwordHash;
    }

    public Long getId() {
        return id;
    }

    public String getAccount() {
        return account;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getRole() {
        return role;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getTotpSecret() {
        return totpSecret;
    }

    public void setTotpSecret(String totpSecret) {
        this.totpSecret = totpSecret;
    }

    public boolean isDemoVisible() {
        return demoVisible;
    }

    public void setDemoVisible(boolean demoVisible) {
        this.demoVisible = demoVisible;
    }

    public int getFailedCount() {
        return failedCount;
    }

    public void setFailedCount(int failedCount) {
        this.failedCount = failedCount;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public void setLockedUntil(Instant lockedUntil) {
        this.lockedUntil = lockedUntil;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public void setLastLoginAt(Instant lastLoginAt) {
        this.lastLoginAt = lastLoginAt;
    }
}