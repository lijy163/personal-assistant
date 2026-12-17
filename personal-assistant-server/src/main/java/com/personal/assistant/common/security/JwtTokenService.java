package com.personal.assistant.common.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

/**
 * JWT 令牌生成与解析服务。
 */
@Component
public class JwtTokenService {

    private final SecretKey signingKey;
    private final long expirationMinutes;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private int version(long userId){
        return db.queryForObject("select coalesce(max(auth_version),-1) from user_account where enabled and id=?",Integer.class,userId);
    }

    public JwtTokenService(JwtProperties properties,org.springframework.jdbc.core.JdbcTemplate db) {
        this.db=db;
        this.signingKey = Keys.hmacShaKeyFor(properties.getSecret().getBytes(StandardCharsets.UTF_8));
        this.expirationMinutes = properties.getExpirationMinutes();
    }

    public String generateToken(Long userId, String username) {
        Instant now = Instant.now();
        Instant expiry = now.plusSeconds(expirationMinutes * 60);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username).claim("ver",version(userId))
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(signingKey)
                .compact();
    }

    public Claims parseToken(String token) {
        Claims claims=Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        if(!Integer.valueOf(version(Long.parseLong(claims.getSubject()))).equals(claims.getOrDefault("ver",0)))throw new io.jsonwebtoken.JwtException("会话已失效");
        return claims;
    }
}
