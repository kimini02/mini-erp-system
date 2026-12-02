package com.minierp.backend.global.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;
import javax.crypto.SecretKey;
import java.util.Collections;
import java.util.Date;

@Component
public class JwtTokenProvider {
    private static final String VERSION_CLAIM_KEY = "ver";
    @Value("${jwt.secret}")
    private String secretKey;
    @Value("${jwt.access-token-expiration-ms:3600000}")
    private long accessTokenExpirationMs;
    private SecretKey key;
    @PostConstruct
    public void init() {
        byte[] keyBytes = Decoders.BASE64.decode(secretKey);
        this.key = Keys.hmacShaKeyFor(keyBytes);
    }

    public String generateAccessToken(String subject, int tokenVersion) {
        return generateAccessToken(subject, tokenVersion, accessTokenExpirationMs);
    }

    /** 시연 토큰처럼 만료 시각을 직접 정해야 할 때 쓴다. */
    public String generateAccessToken(String subject, int tokenVersion, long expirationMs) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + expirationMs);
        return Jwts.builder()
                .subject(subject)
                .claim(VERSION_CLAIM_KEY, tokenVersion)
                .issuedAt(now)
                .expiration(expiry)
                .signWith(key)
                .compact();
    }

    public Authentication getAuthentication(String token, String role) {
        Claims claims = getClaims(token);
        String normalizedRole = role == null ? "USER" : role;
        SimpleGrantedAuthority authority = new SimpleGrantedAuthority("ROLE_" + normalizedRole);
        return new UsernamePasswordAuthenticationToken(claims.getSubject(), token,
                Collections.singletonList(authority));
    }

    public long getAccessTokenExpirationSeconds() {
        return accessTokenExpirationMs / 1000;
    }

    public Integer getTokenVersion(String token) {
        return getClaims(token).get(VERSION_CLAIM_KEY, Integer.class);
    }

    public String getSubject(String token) {
        return getClaims(token).getSubject();
    }

    public boolean validateToken(String token) {
        try {
            getClaims(token);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private Claims getClaims(String token) {
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }
}
