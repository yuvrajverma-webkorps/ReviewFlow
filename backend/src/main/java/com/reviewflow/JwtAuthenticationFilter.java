package com.reviewflow;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {
  private final TokenService tokens;
  private final AuthService auth;

  public JwtAuthenticationFilter(TokenService tokens, AuthService auth) {
    this.tokens = tokens;
    this.auth = auth;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest r) {
    String p = r.getServletPath();
    if (p.equals("/api/v1/auth/me") || p.equals("/api/v1/auth/change-password")) return false;
    return p.startsWith("/api/v1/auth/")
        || p.equals("/actuator/health")
        || p.startsWith("/v3/api-docs")
        || p.startsWith("/swagger-ui")
        || p.equals("/error");
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String raw = null;
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header != null && header.startsWith("Bearer ")) raw = header.substring(7);
    if (raw == null && request.getCookies() != null)
      for (Cookie c : request.getCookies())
        if ("REVIEWFLOW_TOKEN".equals(c.getName())) {
          raw = c.getValue();
          break;
        }
    if (raw == null) {
      chain.doFilter(request, response);
      return;
    }
    try {
      TokenService.Verified verified = tokens.verify(raw);
      if (!auth.activeToken(verified)) throw new IllegalArgumentException("Revoked token");
      AuthService.AuthenticatedUser user = auth.loadUser(verified.userId());
      if (user == null) throw new IllegalArgumentException("Inactive account");
      List<SimpleGrantedAuthority> authorities = new ArrayList<>();
      authorities.add(new SimpleGrantedAuthority("ROLE_" + user.role()));
      user.permissions().forEach(p -> authorities.add(new SimpleGrantedAuthority("PERM_" + p)));
      var principal =
          new UsernamePasswordAuthenticationToken(Long.toString(user.id()), null, authorities);
      principal.setDetails(user);
      SecurityContextHolder.getContext().setAuthentication(principal);
      chain.doFilter(request, response);
    } catch (Exception e) {
      SecurityContextHolder.clearContext();
      response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      response.setContentType("application/problem+json");
      response
          .getWriter()
          .write(
              "{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,\"detail\":\"Access"
                  + " token is invalid, expired, or revoked\"}");
    }
  }
}
