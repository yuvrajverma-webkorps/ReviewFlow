package com.reviewflow;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class TokenService {
  private final SecretKey key;
  private final String issuer, audience;
  private final long ttlSeconds;

  public TokenService(
      @Value("${application.security.jwt.secret-key}") String secret,
      @Value("${application.security.jwt.issuer}") String issuer,
      @Value("${application.security.jwt.audience}") String audience,
      @Value("${application.security.jwt.access-ttl-seconds:900}") long ttlSeconds) {
    this.key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret));
    this.issuer = issuer;
    this.audience = audience;
    this.ttlSeconds = ttlSeconds;
  }

  public Issued issue(long userId, String email) {
    String jti = UUID.randomUUID().toString();
    Instant now = Instant.now(), expires = now.plusSeconds(ttlSeconds);
    String token =
        Jwts.builder()
            .issuer(issuer)
            .audience()
            .add(audience)
            .and()
            .subject(Long.toString(userId))
            .id(jti)
            .claim("email", email)
            .issuedAt(Date.from(now))
            .expiration(Date.from(expires))
            .signWith(key, Jwts.SIG.HS256)
            .compact();
    return new Issued(token, jti, userId, expires);
  }

  public Verified verify(String raw) {
    Claims c =
        Jwts.parser()
            .verifyWith(key)
            .requireIssuer(issuer)
            .requireAudience(audience)
            .build()
            .parseSignedClaims(raw)
            .getPayload();
    String id = c.getSubject(), jti = c.getId();
    if (id == null || jti == null || c.getExpiration() == null)
      throw new IllegalArgumentException("Required JWT claims missing");
    return new Verified(
        Long.parseLong(id), jti, c.get("email", String.class), c.getExpiration().toInstant());
  }

  public record Issued(String value, String jti, long userId, Instant expiresAt) {}

  public record Verified(long userId, String jti, String email, Instant expiresAt) {}
}
