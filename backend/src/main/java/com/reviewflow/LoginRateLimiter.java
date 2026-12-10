package com.reviewflow;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class LoginRateLimiter {
  private static final DefaultRedisScript<Long> WINDOW =
      new DefaultRedisScript<>(
          "local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('EXPIRE',KEYS[1],ARGV[1]);"
              + " end; return n",
          Long.class);
  private final StringRedisTemplate redis;

  public LoginRateLimiter(StringRedisTemplate redis) {
    this.redis = redis;
  }

  public void check(String sourceIp) {
    String key = "reviewflow:login:ip:" + digest(sourceIp == null ? "unknown" : sourceIp);
    try {
      Long count =
          redis.execute(
              WINDOW, java.util.List.of(key), Long.toString(Duration.ofMinutes(15).toSeconds()));
      if (count != null && count > 30)
        throw new ResponseStatusException(
            HttpStatus.TOO_MANY_REQUESTS, "Too many sign-in attempts. Try again later.");
    } catch (ResponseStatusException e) {
      throw e;
    } catch (RuntimeException redisUnavailable) {
      /* The per-account lockout remains active if Redis is unavailable. */
    }
  }

  private String digest(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
