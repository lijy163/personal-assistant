package com.personal.assistant.common.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;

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

    public void revokeAll(long uid){
        db.update("update user_account set auth_version=auth_version+1 where id=?",uid);
        db.update("delete from login_session where user_id=?",uid);
    }
    public void logout(long uid,HttpServletRequest request){
        db.update("delete from login_session where id=? and user_id=?",request.getAttribute("sessionId"),uid);
    }
    public static String device(String ua){
        if(ua==null)return "未知设备";
        String os=ua.contains("Android")?"Android":ua.contains("iPhone")?"iPhone":ua.contains("iPad")?"iPad":
            ua.contains("Windows")?"Windows":ua.contains("Mac OS")?"macOS":ua.contains("Linux")?"Linux":"其他系统";
        String app=ua.contains("MicroMessenger")?"微信":ua.contains("Edg")?"Edge":ua.contains("Firefox")?"Firefox":
            ua.contains("Chrome")||ua.contains("CriOS")?"Chrome":ua.contains("Safari")?"Safari":"其他客户端";
        return os+" · "+app;
    }
    public String generateToken(Long userId, String username,HttpServletRequest request) {
        Instant now = Instant.now();
        Instant expiry = now.plusSeconds(expirationMinutes * 60);
        UUID id=UUID.randomUUID();
        int ver=version(userId);
        db.update("delete from login_session where user_id=? and (expires_at<=now() or version<>?)",userId,ver);
        db.update("insert into login_session(id,user_id,version,device,expires_at) values(?,?,?,?,?)",
            id,userId,ver,device(request.getHeader("User-Agent")),java.sql.Timestamp.from(expiry));
        return Jwts.builder().id(id.toString())
                .subject(String.valueOf(userId))
                .claim("username", username).claim("ver",ver)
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
        if(claims.getId()==null)throw new JwtException("请重新登录");
        var id=UUID.fromString(claims.getId());
        Boolean active=db.queryForObject("""
            with valid as (
              select s.id,s.seen_at from login_session s join user_account u on u.id=s.user_id
              where s.id=? and s.user_id=? and u.enabled and s.version=u.auth_version and s.version=? and s.expires_at>now()
            ), touch as (
              update login_session set seen_at=now() where id in (select id from valid where seen_at<now()-interval '5 minutes')
            ) select exists(select 1 from valid)
            """,Boolean.class,id,Long.parseLong(claims.getSubject()),claims.get("ver",Integer.class));
        if(!Boolean.TRUE.equals(active))throw new io.jsonwebtoken.JwtException("会话已失效");
        return claims;
    }
}
