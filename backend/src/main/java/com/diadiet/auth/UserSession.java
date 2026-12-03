package com.diadiet.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 会话表：只存令牌的 SHA-256 摘要，不存明文令牌。
 * <p>
 * 用"不透明令牌 + 服务端记录"而不是 JWT：能吊销、能在库里看谁还登着，
 * 而且不用为了一个课程项目再引一套签名库。
 */
@Entity
@Table(name = "user_session", indexes = @Index(name = "idx_session_token", columnList = "token_hash"))
public class UserSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false, length = 16)
    private String role;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "user_agent", length = 200)
    private String userAgent;

    protected UserSession() {
    }

    public UserSession(String tokenHash, Long userId, String role, Instant expiresAt, String userAgent) {
        this.tokenHash = tokenHash;
        this.userId = userId;
        this.role = role;
        this.expiresAt = expiresAt;
        this.userAgent = userAgent;
    }

    public Long getId() {
        return id;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public Long getUserId() {
        return userId;
    }

    public String getRole() {
        return role;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public String getUserAgent() {
        return userAgent;
    }
}