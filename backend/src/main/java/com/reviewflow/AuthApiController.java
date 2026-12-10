package com.reviewflow;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthApiController {
  private final AuthService service;
  private final LoginRateLimiter loginRateLimiter;

  @Value("${application.security.cookies.secure:false}")
  private boolean secure;

  @Value("${application.security.jwt.access-ttl-seconds:900}")
  private long accessSeconds;

  @Value("${application.security.jwt.refresh-ttl-seconds:2592000}")
  private long refreshSeconds;

  public AuthApiController(AuthService service, LoginRateLimiter loginRateLimiter) {
    this.service = service;
    this.loginRateLimiter = loginRateLimiter;
  }

  @GetMapping("/csrf")
  public Map<String, String> csrf(CsrfToken token) {
    return Map.of("token", token.getToken());
  }

  @PostMapping("/login")
  public ResponseEntity<?> login(@Valid @RequestBody LoginRequest b, HttpServletRequest r) {
    loginRateLimiter.check(r.getRemoteAddr());
    var x = service.login(b.email(), b.password(), r.getRemoteAddr());
    return issued(x, HttpStatus.OK);
  }

  @PostMapping("/refresh")
  public ResponseEntity<?> refresh(
      @CookieValue(value = "REVIEWFLOW_REFRESH", required = false) String token) {
    var x = service.refresh(token);
    if (x == null)
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("success", false, "message", "Refresh session is invalid or expired"));
    return issued(x, HttpStatus.OK);
  }

  @PostMapping("/logout")
  public ResponseEntity<Void> logout(
      @CookieValue(value = "REVIEWFLOW_REFRESH", required = false) String refresh,
      @CookieValue(value = "REVIEWFLOW_TOKEN", required = false) String access) {
    service.logout(refresh, access);
    return ResponseEntity.noContent()
        .header("Set-Cookie", clear("REVIEWFLOW_TOKEN", "/").toString())
        .header("Set-Cookie", clear("REVIEWFLOW_REFRESH", "/api/v1/auth").toString())
        .build();
  }

  @PostMapping("/forgot-password")
  public Map<String, Object> forgot(@Valid @RequestBody ForgotRequest b) {
    var x = service.forgotPassword(b.email());
    var out = new LinkedHashMap<String, Object>();
    out.put("success", true);
    out.put("message", x.message());
    if (x.developmentToken() != null) {
      out.put("developmentOnlyResetToken", x.developmentToken());
      out.put("expiresInMinutes", 30);
    }
    return out;
  }

  @PostMapping("/reset-password")
  public Map<String, Object> reset(@Valid @RequestBody ResetRequest b) {
    service.resetPassword(b.token(), b.password());
    return Map.of("success", true, "message", "Password updated; sign in again.");
  }

  @PostMapping("/change-password")
  public ResponseEntity<Void> change(@Valid @RequestBody ChangePassword b, Authentication a) {
    service.changePassword(Long.parseLong(a.getName()), b.currentPassword(), b.newPassword());
    return ResponseEntity.noContent()
        .header("Set-Cookie", clear("REVIEWFLOW_TOKEN", "/").toString())
        .header("Set-Cookie", clear("REVIEWFLOW_REFRESH", "/api/v1/auth").toString())
        .build();
  }

  @GetMapping("/me")
  public Object me(Authentication a) {
    return service.loadUser(Long.parseLong(a.getName()));
  }

  private ResponseEntity<Map<String, Object>> issued(AuthService.LoginResult x, HttpStatus status) {
    var body = new LinkedHashMap<String, Object>();
    body.put("success", true);
    body.put("user", x.user());
    body.put("tokenType", "Bearer");
    body.put("expiresInSeconds", accessSeconds);
    return ResponseEntity.status(status)
        .header(
            "Set-Cookie",
            cookie("REVIEWFLOW_TOKEN", x.accessToken(), "/", accessSeconds).toString())
        .header(
            "Set-Cookie",
            cookie("REVIEWFLOW_REFRESH", x.refreshToken(), "/api/v1/auth", refreshSeconds)
                .toString())
        .body(body);
  }

  private ResponseCookie cookie(String name, String value, String path, long age) {
    return ResponseCookie.from(name, value)
        .httpOnly(true)
        .secure(secure)
        .sameSite("Strict")
        .path(path)
        .maxAge(Duration.ofSeconds(age))
        .build();
  }

  private ResponseCookie clear(String name, String path) {
    return cookie(name, "", path, 0);
  }

  public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {}

  public record ForgotRequest(@NotBlank @Email String email) {}

  public record ResetRequest(
      @NotBlank String token, @NotBlank @Size(min = 12, max = 100) String password) {}

  public record ChangePassword(
      @NotBlank String currentPassword, @NotBlank @Size(min = 12, max = 100) String newPassword) {}
}
