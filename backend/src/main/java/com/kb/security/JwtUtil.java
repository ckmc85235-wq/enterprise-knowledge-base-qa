package com.kb.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;

@Slf4j
@Component
public class JwtUtil {

    @Value("${jwt.secret}")
    private String secret;

    private SecretKey key;

    /**
     * 密钥在建容器时确定一次：短密钥直接拒绝启动，不再静默零填充
     * （零填充会把 1 字节口令变成可离线爆破的 32 字节 HMAC key）。
     */
    @PostConstruct
    void requireSecret() {
        if (secret == null || secret.isBlank() || secret.startsWith("defaultChangeMePlease")) {
            throw new IllegalStateException("KB_JWT_SECRET is required");
        }
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException e) {
            keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        }
        if (keyBytes.length < 32) {
            throw new IllegalStateException("KB_JWT_SECRET must be at least 32 bytes (got " + keyBytes.length + ")");
        }
        this.key = Keys.hmacShaKeyFor(keyBytes);
    }

    /** 访问令牌有效期 2 小时：配合刷新令牌（7 天，入库可吊销）使用，大幅缩短泄露窗口 */
    private static final long EXPIRATION = 2 * 60 * 60 * 1000L;

    public long getAccessTtlSeconds() {
        return EXPIRATION / 1000;
    }

    private SecretKey getKey() {
        return key;
    }

    public String createToken(Long userId, String username, String role) {
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("name", username)
                .claim("role", role)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + EXPIRATION))
                .signWith(getKey())
                .compact();
    }

    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(getKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public boolean validateToken(String token) {
        try {
            Claims claims = parseToken(token);
            Date exp = claims.getExpiration();
            if (exp == null) {
                return false;
            }
            return !exp.before(new Date());
        } catch (Exception e) {
            log.warn("JWT validate failed: {}", e.getMessage());
            return false;
        }
    }

    public Long getUserId(Claims claims) {
        return Long.valueOf(claims.getSubject());
    }

    public long getIssuedAtSec(Claims claims) {
        Date iat = claims.getIssuedAt();
        return iat == null ? 0L : iat.getTime() / 1000;
    }

    public String getUsername(Claims claims) {
        return claims.get("name", String.class);
    }

    public String getRole(Claims claims) {
        return claims.get("role", String.class);
    }
}
