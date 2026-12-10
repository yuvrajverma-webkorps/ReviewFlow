package com.reviewflow;

import static org.junit.jupiter.api.Assertions.*;

import io.jsonwebtoken.JwtException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class TokenServiceTest {
  private static final String SECRET =
      Base64.getEncoder()
          .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
  private final TokenService tokens = new TokenService(SECRET, "reviewflow", "reviewflow-api", 900);

  @Test
  void issueAndVerifyStandardsCompliantJwt() {
    var issued = tokens.issue(42, "lead@example.test");
    assertEquals(3, issued.value().split("\\.").length);
    var verified = tokens.verify(issued.value());
    assertEquals(42, verified.userId());
    assertEquals(issued.jti(), verified.jti());
    assertEquals("lead@example.test", verified.email());
  }

  @Test
  void rejectTamperedSignature() {
    String[] parts = tokens.issue(7, "dev@example.test").value().split("\\.");
    parts[2] = (parts[2].startsWith("A") ? "B" : "A") + parts[2].substring(1);
    assertThrows(JwtException.class, () -> tokens.verify(String.join(".", parts)));
  }

  @Test
  void rejectMalformedToken() {
    assertThrows(JwtException.class, () -> tokens.verify("not-a-token"));
  }
}
