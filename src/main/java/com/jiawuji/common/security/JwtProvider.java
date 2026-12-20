package com.jiawuji.common.security;

import com.jiawuji.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Set;

/** JWT 签发与校验，sub 存 userId。 */
@Component
public class JwtProvider {

    private static final Set<String> PLACEHOLDER_SECRETS = Set.of(
            "dev-only-secret-change-me-please-32bytes-min",
            "change-me-to-a-random-48-byte-secret"
    );

    private final SecretKey key;
    private final Duration ttl;

    public JwtProvider(AppProperties properties, Environment environment) {
        String rawSecret = properties.getJwt().getSecret();
        if (environment.acceptsProfiles(Profiles.of("prod"))
                && (rawSecret == null || PLACEHOLDER_SECRETS.contains(rawSecret.trim()))) {
            throw new IllegalStateException("生产环境禁止使用占位 JWT_SECRET，请配置随机强密钥");
        }
        byte[] secret = (rawSecret == null ? "" : rawSecret).getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("JWT secret 至少 32 字节，请通过 JWT_SECRET 配置");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.ttl = Duration.ofDays(properties.getJwt().getExpireDays());
    }

    public String issue(long userId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key)
                .compact();
    }

    /** 解析 userId，非法或过期返回 null，由调用方决定如何响应。 */
    public Long parseUserId(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return Long.valueOf(claims.getSubject());
        } catch (JwtException | IllegalArgumentException ex) {
            return null;
        }
    }
}
