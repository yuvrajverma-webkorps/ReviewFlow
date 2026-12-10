package com.reviewflow;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/integrations/github")
@PreAuthorize("hasAuthority('PERM_SCM_MANAGE')")
public class GitHubIntegrationController {
  private final JdbcTemplate db;
  private final AuthService auth;
  private final GitHubIntegrationService integrations;

  public GitHubIntegrationController(
      JdbcTemplate db, AuthService auth, GitHubIntegrationService integrations) {
    this.db = db;
    this.auth = auth;
    this.integrations = integrations;
  }

  @GetMapping("/connections")
  public List<Map<String, Object>> connections(
      @RequestParam(required = false) Long teamId, Authentication authentication) {
    var user = current(authentication);
    return integrations.connections(user.id(), user.role().equals("ADMIN"), teamId);
  }

  @PostMapping("/connections")
  public Map<String, Object> connect(
      @Valid @RequestBody ConnectRequest request, Authentication authentication) {
    var user = current(authentication);
    long teamId =
        user.role().equals("ADMIN")
            ? request.teamId()
            : requireOwnTeam(user.teamId(), request.teamId());
    if (db.queryForList("SELECT id FROM teams WHERE id=?", teamId).isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an existing team");
    }
    return integrations.connect(request.token(), teamId, user.id());
  }

  @GetMapping("/connections/{id}/repositories")
  public List<Map<String, Object>> repositories(
      @PathVariable @Positive long id, Authentication authentication) {
    var user = current(authentication);
    return integrations.discover(id, user.id(), user.role().equals("ADMIN"), user.teamId());
  }

  @PutMapping("/connections/{id}/repositories")
  public Map<String, Object> selectRepositories(
      @PathVariable @Positive long id,
      @Valid @RequestBody RepositorySelection request,
      Authentication authentication) {
    var user = current(authentication);
    return integrations.selectRepositories(
        id, request.repositoryIds(), user.id(), user.role().equals("ADMIN"), user.teamId());
  }

  @PostMapping("/connections/{id}/sync")
  public Map<String, Object> sync(@PathVariable @Positive long id, Authentication authentication) {
    var user = current(authentication);
    return integrations.syncNow(id, user.id(), user.role().equals("ADMIN"), user.teamId());
  }

  @DeleteMapping("/connections/{id}")
  public Map<String, Object> disconnect(
      @PathVariable @Positive long id, Authentication authentication) {
    var user = current(authentication);
    integrations.disconnect(id, user.id(), user.role().equals("ADMIN"), user.teamId());
    return Map.of("id", id, "disconnected", true, "pullRequestHistoryRetained", true);
  }

  @GetMapping("/repository-health")
  @PreAuthorize("hasAnyAuthority('PERM_WORKLOAD_READ_ALL','PERM_WORKLOAD_READ_TEAM')")
  public List<Map<String, Object>> repositoryHealth(
      @RequestParam(required = false) Long teamId, Authentication authentication) {
    var user = current(authentication);
    Long scope = user.role().equals("ADMIN") ? teamId : requireOwnTeam(user.teamId(), teamId);
    String sql =
        """
SELECT r.id,r.full_name AS repository,r.html_url AS htmlUrl,c.account_login AS connectedAccount,
  COUNT(p.id) AS openPullRequests,
  COALESCE(SUM(CASE WHEN p.status IN ('PENDING_ASSIGNMENT','ASSIGNED') THEN 1 ELSE 0 END),0) AS waitingForReview,
  COALESCE(SUM(CASE WHEN p.status IN ('PENDING_ASSIGNMENT','ASSIGNED','IN_REVIEW')
    AND COALESCE(p.deadline,DATE_ADD(COALESCE(p.external_created_at,p.created_at),INTERVAL sp.target_hours HOUR))<CURRENT_TIMESTAMP THEN 1 ELSE 0 END),0) AS overdue,
  COALESCE(SUM(CASE WHEN p.priority='CRITICAL' THEN 1 ELSE 0 END),0) AS critical,
  COALESCE(MAX(CASE WHEN p.id IS NOT NULL THEN TIMESTAMPDIFF(HOUR,COALESCE(p.external_created_at,p.created_at),CURRENT_TIMESTAMP) END),0) AS oldestOpenHours
FROM scm_repositories r JOIN scm_connections c ON c.id=r.connection_id AND c.active=1
LEFT JOIN pull_requests p ON p.source_repo_id=r.id AND p.external_state='OPEN' AND p.status NOT IN ('CLOSED','CANCELLED','APPROVED','REJECTED')
LEFT JOIN sla_policies sp ON sp.priority=p.priority
WHERE r.selected=1
"""
            + (scope == null ? "" : " AND c.team_id=?")
            + " GROUP BY r.id,r.full_name,r.html_url,c.account_login ORDER BY overdue"
            + " DESC,oldestOpenHours DESC,r.full_name";
    return scope == null ? db.queryForList(sql) : db.queryForList(sql, scope);
  }

  private AuthService.AuthenticatedUser current(Authentication authentication) {
    try {
      return auth.loadUser(Long.parseLong(authentication.getName()));
    } catch (Exception e) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
    }
  }

  private long requireOwnTeam(Long ownTeam, Long requested) {
    if (ownTeam == null || (requested != null && !ownTeam.equals(requested))) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "This action is limited to your team");
    }
    return ownTeam;
  }

  public record ConnectRequest(
      @NotBlank @Size(max = 500) String token, @NotNull @Positive Long teamId) {}

  public record RepositorySelection(
      @NotNull @Size(max = 500) List<@NotNull @Positive Long> repositoryIds) {}
}
