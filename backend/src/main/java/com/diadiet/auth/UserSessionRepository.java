package com.diadiet.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;

public interface UserSessionRepository extends JpaRepository<UserSession, Long> {
    Optional<UserSession> findByTokenHash(String tokenHash);

    long deleteByExpiresAtBefore(Instant time);

    void deleteByUserId(Long userId);
}