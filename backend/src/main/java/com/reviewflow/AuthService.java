package com.reviewflow;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {
  private static final int MAX_FAILURES = 5;
  private final JdbcTemplate db;
  private final PasswordEncoder passwords;
  private final TokenService jwt;
  private final SecureRandom random = new SecureRandom();
  private final String dummyHash;

  @Value("${application.security.jwt.refresh-ttl-seconds:2592000}")
  private long refreshTtl;

  @Value("${application.security.password-reset.expose-token:false}")
  private boolean exposeResetToken;

  public AuthService(JdbcTemplate db, PasswordEncoder passwords, TokenService jwt) {
    this.db = db;
    this.passwords = passwords;
    this.jwt = jwt;
    this.dummyHash = passwords.encode(UUID.randomUUID().toString());
  }

  @Transactional(noRollbackFor = ResponseStatusException.class)
  public LoginResult login(String email, String password, String ip) {
    String normalized = email.trim().toLowerCase(java.util.Locale.ROOT);
    var rows =
        db.queryForList(
            "SELECT"
                + " id,name,email,password_hash,role,team_id,active,failed_login_attempts,locked_until"
                + " FROM users WHERE email=? FOR UPDATE",
            normalized);
    if (rows.isEmpty()) {
      passwords.matches(password, dummyHash);
      audit(null, normalized, false, ip);
      throw unauthorized();
    }
    var u = rows.get(0);
    long id = ((Number) u.get("id")).longValue();
    boolean active = Boolean.TRUE.equals(u.get("active"));
    Object lock = u.get("locked_until");
    if (!active
        || (lock instanceof java.sql.Timestamp ts && ts.toInstant().isAfter(Instant.now()))) {
      passwords.matches(password, (String) u.get("password_hash"));
      audit(id, normalized, false, ip);
      throw unauthorized();
    }
    if (!passwords.matches(password, (String) u.get("password_hash"))) {
      int failures = ((Number) u.get("failed_login_attempts")).intValue() + 1;
      db.update(
          "UPDATE users SET failed_login_attempts=?,locked_until=IF(? >="
              + " ?,DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 15 MINUTE),NULL) WHERE id=?",
          failures,
          failures,
          MAX_FAILURES,
          id);
      audit(id, normalized, false, ip);
      throw unauthorized();
    }
    db.update("UPDATE users SET failed_login_attempts=0,locked_until=NULL WHERE id=?", id);
    audit(id, normalized, true, ip);
    String family = UUID.randomUUID().toString(), refresh = rawToken();
    saveRefresh(family, id, refresh);
    TokenService.Issued access = saveAccess(family, id, (String) u.get("email"));
    return new LoginResult(access.value(), refresh, publicUser(u));
  }

  @Transactional
  public LoginResult refresh(String raw) {
    if (raw == null || raw.isBlank()) return null;
    var rows =
        db.queryForList(
            "SELECT id,family_id,user_id,expires_at,revoked_at FROM refresh_tokens WHERE"
                + " token_hash=? FOR UPDATE",
            hash(raw));
    if (rows.isEmpty()) return null;
    var old = rows.get(0);
    long tokenId = ((Number) old.get("id")).longValue(),
        userId = ((Number) old.get("user_id")).longValue();
    String family = (String) old.get("family_id");
    if (old.get("revoked_at") != null) {
      revokeFamily(family);
      return null;
    }
    if (((java.sql.Timestamp) old.get("expires_at")).toInstant().isBefore(Instant.now())) {
      revokeFamily(family);
      return null;
    }
    var users =
        db.queryForList(
            "SELECT id,name,email,role,team_id,active,locked_until FROM users WHERE id=? FOR"
                + " UPDATE",
            userId);
    if (users.isEmpty() || !Boolean.TRUE.equals(users.get(0).get("active"))) {
      revokeFamily(family);
      return null;
    }
    var u = users.get(0);
    if (u.get("locked_until") instanceof java.sql.Timestamp ts
        && ts.toInstant().isAfter(Instant.now())) {
      revokeFamily(family);
      return null;
    }
    String next = rawToken(), nextHash = hash(next);
    db.update(
        "UPDATE refresh_tokens SET revoked_at=CURRENT_TIMESTAMP,replaced_by_hash=? WHERE id=?",
        nextHash,
        tokenId);
    saveRefresh(family, userId, next);
    TokenService.Issued access = saveAccess(family, userId, (String) u.get("email"));
    return new LoginResult(access.value(), next, publicUser(u));
  }

  @Transactional
  public void logout(String refresh, String access) {
    if (refresh != null && !refresh.isBlank()) {
      String h = hash(refresh);
      var family =
          db.queryForList("SELECT family_id FROM refresh_tokens WHERE token_hash=? FOR UPDATE", h);
      if (!family.isEmpty()) revokeFamily((String) family.get(0).get("family_id"));
    }
    if (access != null && !access.isBlank())
      try {
        TokenService.Verified v = jwt.verify(access);
        db.update("UPDATE access_tokens SET revoked_at=CURRENT_TIMESTAMP WHERE jti=?", v.jti());
      } catch (Exception ignored) {
      }
  }

  @Transactional
  public ResetResult forgotPassword(String email) {
    String normalized = email.trim().toLowerCase(java.util.Locale.ROOT);
    var rows = db.queryForList("SELECT id FROM users WHERE email=? AND active=1", normalized);
    if (rows.isEmpty())
      return new ResetResult(
          "If the account exists, password reset instructions will be sent.", null);
    long id = ((Number) rows.get(0).get("id")).longValue();
    String raw = rawToken();
    db.update(
        "INSERT INTO password_reset_tokens(user_id,token_hash,expires_at)"
            + " VALUES(?,?,DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 30 MINUTE))",
        id,
        hash(raw));
    db.update(
        "INSERT INTO notifications(user_id,kind,message) VALUES(?,'PASSWORD_RESET_REQUESTED','A"
            + " password reset was requested for this account.')",
        id);
    return new ResetResult(
        "If the account exists, password reset instructions will be sent.",
        exposeResetToken ? raw : null);
  }

  @Transactional
  public void resetPassword(String raw, String next) {
    if (raw == null || raw.isBlank() || next == null || next.length() < 12)
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "A valid reset token and a password of at least 12 characters are required");
    var rows =
        db.queryForList(
            "SELECT id,user_id,expires_at,used_at FROM password_reset_tokens WHERE token_hash=? FOR"
                + " UPDATE",
            hash(raw));
    if (rows.isEmpty())
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Reset token is invalid or expired");
    var t = rows.get(0);
    if (t.get("used_at") != null
        || ((java.sql.Timestamp) t.get("expires_at")).toInstant().isBefore(Instant.now()))
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Reset token is invalid or expired");
    long id = ((Number) t.get("id")).longValue(), userId = ((Number) t.get("user_id")).longValue();
    db.update(
        "UPDATE users SET password_hash=?,failed_login_attempts=0,locked_until=NULL WHERE id=?",
        passwords.encode(next),
        userId);
    db.update("UPDATE password_reset_tokens SET used_at=CURRENT_TIMESTAMP WHERE id=?", id);
    db.update(
        "UPDATE refresh_tokens SET revoked_at=CURRENT_TIMESTAMP WHERE user_id=? AND revoked_at IS"
            + " NULL",
        userId);
    db.update(
        "UPDATE access_tokens SET revoked_at=CURRENT_TIMESTAMP WHERE user_id=? AND revoked_at IS"
            + " NULL",
        userId);
  }

  @Transactional
  public void changePassword(long id, String current, String next) {
    var u = db.queryForList("SELECT password_hash FROM users WHERE id=? FOR UPDATE", id);
    if (u.isEmpty() || !passwords.matches(current, (String) u.get(0).get("password_hash")))
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Current password is incorrect");
    if (next == null || next.length() < 12)
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "New password must contain at least 12 characters");
    db.update(
        "UPDATE users SET password_hash=?,failed_login_attempts=0,locked_until=NULL WHERE id=?",
        passwords.encode(next),
        id);
    db.update(
        "UPDATE refresh_tokens SET revoked_at=CURRENT_TIMESTAMP WHERE user_id=? AND revoked_at IS"
            + " NULL",
        id);
    db.update(
        "UPDATE access_tokens SET revoked_at=CURRENT_TIMESTAMP WHERE user_id=? AND revoked_at IS"
            + " NULL",
        id);
  }

  public boolean activeToken(TokenService.Verified token) {
    Integer n =
        db.queryForObject(
            "SELECT COUNT(*) FROM access_tokens WHERE jti=? AND user_id=? AND revoked_at IS NULL"
                + " AND expires_at>CURRENT_TIMESTAMP",
            Integer.class,
            token.jti(),
            token.userId());
    return n != null && n == 1;
  }

  public AuthenticatedUser loadUser(long id) {
    var rows =
        db.queryForList("SELECT id,name,email,role,team_id,active FROM users WHERE id=?", id);
    if (rows.isEmpty() || !Boolean.TRUE.equals(rows.get(0).get("active"))) return null;
    var u = rows.get(0);
    String role = (String) u.get("role");
    var permissions =
        db.queryForList(
            "SELECT permission_name FROM role_permissions WHERE role_name=?", String.class, role);
    return new AuthenticatedUser(
        id,
        (String) u.get("name"),
        (String) u.get("email"),
        role,
        u.get("team_id") == null ? null : ((Number) u.get("team_id")).longValue(),
        permissions);
  }

  private void saveRefresh(String family, long userId, String raw) {
    db.update(
        "INSERT INTO refresh_tokens(family_id,user_id,token_hash,expires_at)"
            + " VALUES(?,?,?,DATE_ADD(CURRENT_TIMESTAMP,INTERVAL ? SECOND))",
        family,
        userId,
        hash(raw),
        refreshTtl);
  }

  private TokenService.Issued saveAccess(String family, long userId, String email) {
    var a = jwt.issue(userId, email);
    db.update(
        "INSERT INTO access_tokens(jti,family_id,user_id,expires_at) VALUES(?,?,?,?)",
        a.jti(),
        family,
        userId,
        java.sql.Timestamp.from(a.expiresAt()));
    return a;
  }

  private void revokeFamily(String family) {
    db.update(
        "UPDATE refresh_tokens SET revoked_at=COALESCE(revoked_at,CURRENT_TIMESTAMP) WHERE"
            + " family_id=?",
        family);
    db.update(
        "UPDATE access_tokens SET revoked_at=COALESCE(revoked_at,CURRENT_TIMESTAMP) WHERE"
            + " family_id=?",
        family);
  }

  private void audit(Long id, String email, boolean ok, String ip) {
    db.update(
        "INSERT INTO login_audit_events(user_id,email,success,source_ip) VALUES(?,?,?,?)",
        id,
        email,
        ok,
        ip);
  }

  private Map<String, Object> publicUser(Map<String, Object> u) {
    return Map.of(
        "id",
        u.get("id"),
        "name",
        u.get("name"),
        "email",
        u.get("email"),
        "role",
        u.get("role"),
        "teamId",
        u.get("team_id") == null ? 0 : u.get("team_id"));
  }

  private String rawToken() {
    byte[] b = new byte[48];
    random.nextBytes(b);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }

  private String hash(String raw) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private ResponseStatusException unauthorized() {
    return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
  }

  public record LoginResult(String accessToken, String refreshToken, Map<String, Object> user) {}

  public record ResetResult(String message, String developmentToken) {}

  public record AuthenticatedUser(
      long id, String name, String email, String role, Long teamId, List<String> permissions) {}
}
