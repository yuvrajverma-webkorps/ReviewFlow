package com.reviewflow;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class GitHubIntegrationService {
  private static final String API = "https://api.github.com";
  private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST_TYPE =
      new ParameterizedTypeReference<>() {};
  private final JdbcTemplate db;
  private final RestClient client;
  private final GitHubTokenVault vault;
  private final ReviewFlowApi domain;

  public GitHubIntegrationService(
      JdbcTemplate db, RestClient.Builder builder, GitHubTokenVault vault, ReviewFlowApi domain) {
    this.db = db;
    this.client =
        builder
            .baseUrl(API)
            .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
            .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
            .build();
    this.vault = vault;
    this.domain = domain;
  }

  public Map<String, Object> connect(String token, long teamId, long actorId) {
    if (token == null || token.isBlank() || token.length() > 500) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Enter a valid GitHub personal access token");
    }
    Map<String, Object> identity = githubGet(token.trim(), "/user", MAP_TYPE);
    String login = text(identity.get("login"));
    if (login.isBlank())
      throw new ResponseStatusException(
          HttpStatus.BAD_GATEWAY, "GitHub did not return an account name");
    String encrypted = vault.encrypt(token.trim());
    db.update(
        "INSERT INTO scm_connections(provider,account_login,token_ciphertext,team_id,created_by)"
            + " VALUES('GITHUB',?,?,?,?)",
        login,
        encrypted,
        teamId,
        actorId);
    long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    db.update(
        "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,detail)"
            + " VALUES(?,'GITHUB_CONNECTED','SCM_CONNECTION',?,'GitHub account connected')",
        actorId,
        id);
    return connection(id);
  }

  public List<Map<String, Object>> connections(long actorId, boolean admin, Long teamId) {
    if (!admin && teamId != null) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    String sql =
        "SELECT c.id,c.provider,c.account_login,c.team_id AS teamId,t.name AS"
            + " teamName,c.active,c.last_synced_at AS lastSyncedAt,c.last_sync_status AS"
            + " lastSyncStatus,c.last_sync_error AS lastSyncError,c.created_at AS createdAt,(SELECT"
            + " COUNT(*) FROM scm_repositories r WHERE r.connection_id=c.id AND r.selected=1) AS"
            + " selectedRepositories FROM scm_connections c JOIN teams t ON t.id=c.team_id";
    if (admin)
      return teamId == null
          ? db.queryForList(sql + " ORDER BY c.created_at DESC")
          : db.queryForList(sql + " WHERE c.team_id=? ORDER BY c.created_at DESC", teamId);
    return db.queryForList(
        sql + " WHERE c.team_id=(SELECT team_id FROM users WHERE id=?) ORDER BY c.created_at DESC",
        actorId);
  }

  public List<Map<String, Object>> discover(
      long connectionId, long actorId, boolean admin, Long actorTeamId) {
    var connection = ownedConnection(connectionId, actorId, admin, actorTeamId);
    String token = vault.decrypt((String) connection.get("token_ciphertext"));
    var repositories = new ArrayList<Map<String, Object>>();
    for (int page = 1; page <= 20; page++) {
      List<Map<String, Object>> results =
          githubGet(
              token,
              "/user/repos?visibility=all&affiliation=owner%2Ccollaborator%2Corganization_member&sort=full_name&per_page=100&page="
                  + page,
              LIST_TYPE);
      for (var repo : results) {
        long remoteId = number(repo.get("id"));
        String fullName = text(repo.get("full_name"));
        String[] parts = fullName.split("/", 2);
        if (remoteId <= 0 || parts.length != 2) continue;
        db.update(
            "INSERT INTO"
                + " scm_repositories(connection_id,provider_repo_id,full_name,owner_login,repository_name,html_url,default_branch,is_private)"
                + " VALUES(?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE"
                + " full_name=VALUES(full_name),owner_login=VALUES(owner_login),repository_name=VALUES(repository_name),html_url=VALUES(html_url),default_branch=VALUES(default_branch),is_private=VALUES(is_private)",
            connectionId,
            remoteId,
            fullName,
            parts[0],
            parts[1],
            text(repo.get("html_url")),
            defaultText(repo.get("default_branch"), "main"),
            Boolean.TRUE.equals(repo.get("private")));
      }
      if (results.size() < 100) break;
    }
    return db.queryForList(
        "SELECT r.id,r.provider_repo_id AS providerRepoId,r.full_name AS fullName,r.html_url AS"
            + " htmlUrl,r.default_branch AS defaultBranch,r.is_private AS"
            + " isPrivate,r.selected,r.last_synced_at AS lastSyncedAt,r.last_sync_status AS"
            + " lastSyncStatus,r.last_sync_error AS lastSyncError FROM scm_repositories r WHERE"
            + " r.connection_id=? ORDER BY r.full_name",
        connectionId);
  }

  @Transactional
  public Map<String, Object> selectRepositories(
      long connectionId, List<Long> repositoryIds, long actorId, boolean admin, Long actorTeamId) {
    ownedConnection(connectionId, actorId, admin, actorTeamId);
    if (repositoryIds == null
        || repositoryIds.size() > 500
        || repositoryIds.stream().anyMatch(x -> x == null || x <= 0)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select up to 500 repositories");
    }
    db.update("UPDATE scm_repositories SET selected=0 WHERE connection_id=?", connectionId);
    for (Long repoId : repositoryIds.stream().distinct().toList()) {
      int changed =
          db.update(
              "UPDATE scm_repositories SET selected=1 WHERE id=? AND connection_id=?",
              repoId,
              connectionId);
      if (changed != 1)
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "A selected repository is not available to this connection");
    }
    return Map.of(
        "connectionId",
        connectionId,
        "selectedRepositories",
        repositoryIds.stream().distinct().count());
  }

  public Map<String, Object> syncNow(
      long connectionId, long actorId, boolean admin, Long actorTeamId) {
    var connection = ownedConnection(connectionId, actorId, admin, actorTeamId);
    return synchronize(connection, actorId);
  }

  @Transactional
  public void disconnect(long connectionId, long actorId, boolean admin, Long actorTeamId) {
    ownedConnection(connectionId, actorId, admin, actorTeamId);
    db.update(
        "UPDATE scm_connections SET"
            + " active=0,token_ciphertext='',last_sync_status='DISCONNECTED',last_sync_error=NULL"
            + " WHERE id=?",
        connectionId);
    db.update(
        "UPDATE scm_repositories SET"
            + " selected=0,last_sync_status='DISCONNECTED',last_sync_error=NULL WHERE"
            + " connection_id=?",
        connectionId);
    db.update(
        "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,detail)"
            + " VALUES(?,'GITHUB_DISCONNECTED','SCM_CONNECTION',?,'GitHub connection removed;"
            + " imported pull request history retained')",
        actorId,
        connectionId);
  }

  @Scheduled(
      fixedDelayString = "${reviewflow.integrations.sync-interval-ms:300000}",
      initialDelayString = "${reviewflow.integrations.initial-delay-ms:60000}")
  public void scheduledSync() {
    for (Map<String, Object> connection :
        db.queryForList("SELECT * FROM scm_connections WHERE active=1 ORDER BY id")) {
      try {
        synchronize(connection, ((Number) connection.get("created_by")).longValue());
      } catch (RuntimeException ignored) {
        /* Per-connection status stores a safe diagnostic. */
      }
    }
  }

  private Map<String, Object> synchronize(Map<String, Object> connection, long actorId) {
    long connectionId = number(connection.get("id"));
    String token = vault.decrypt((String) connection.get("token_ciphertext"));
    var repos =
        db.queryForList(
            "SELECT * FROM scm_repositories WHERE connection_id=? AND selected=1 ORDER BY"
                + " full_name",
            connectionId);
    if (repos.isEmpty())
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Select at least one repository before syncing");
    int imported = 0, updated = 0;
    var errors = new ArrayList<String>();
    for (var repo : repos) {
      long repoId = number(repo.get("id"));
      try {
        List<Map<String, Object>> pullRequests = new ArrayList<>();
        for (int page = 1; page <= 20; page++) {
          String path =
              "/repos/"
                  + encodeSegment(text(repo.get("owner_login")))
                  + "/"
                  + encodeSegment(text(repo.get("repository_name")))
                  + "/pulls?state=all&sort=updated&direction=desc&per_page=100&page="
                  + page;
          List<Map<String, Object>> current = githubGet(token, path, LIST_TYPE);
          pullRequests.addAll(current);
          if (current.size() < 100) break;
        }
        int repoImported = 0;
        for (var pr : pullRequests) if (importOrUpdate(repo, connection, pr)) repoImported++;
        imported += repoImported;
        updated += pullRequests.size() - repoImported;
        db.update(
            "UPDATE scm_repositories SET"
                + " last_synced_at=CURRENT_TIMESTAMP,last_sync_status='OK',last_sync_error=NULL"
                + " WHERE id=?",
            repoId);
      } catch (RuntimeException e) {
        String safe = safeDiagnostic(e);
        errors.add(text(repo.get("full_name")) + ": " + safe);
        db.update(
            "UPDATE scm_repositories SET"
                + " last_synced_at=CURRENT_TIMESTAMP,last_sync_status='ERROR',last_sync_error=?"
                + " WHERE id=?",
            truncate(safe, 500),
            repoId);
      }
    }
    String status = errors.isEmpty() ? "OK" : "PARTIAL";
    String error = errors.isEmpty() ? null : truncate(String.join("; ", errors), 500);
    db.update(
        "UPDATE scm_connections SET"
            + " last_synced_at=CURRENT_TIMESTAMP,last_sync_status=?,last_sync_error=? WHERE id=?",
        status,
        error,
        connectionId);
    db.update(
        "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,detail) VALUES(?,?,"
            + " 'SCM_CONNECTION',?,?)",
        actorId,
        "GITHUB_SYNC_" + status,
        connectionId,
        "Imported " + imported + "; refreshed " + updated + "; repositories " + repos.size());
    return Map.of(
        "connectionId",
        connectionId,
        "status",
        status,
        "repositories",
        repos.size(),
        "imported",
        imported,
        "updated",
        updated,
        "errors",
        errors);
  }

  private boolean importOrUpdate(
      Map<String, Object> repo, Map<String, Object> connection, Map<String, Object> pr) {
    long repoId = number(repo.get("id"));
    String number = String.valueOf(pr.get("number"));
    Map<String, Object> user = asMap(pr.get("user"));
    Map<String, Object> base = asMap(pr.get("base"));
    Map<String, Object> head = asMap(pr.get("head"));
    String externalState = "closed".equalsIgnoreCase(text(pr.get("state"))) ? "CLOSED" : "OPEN";
    String internalStatus = externalState.equals("CLOSED") ? "CLOSED" : "PENDING_ASSIGNMENT";
    String title = truncate(defaultText(pr.get("title"), "Untitled pull request"), 240);
    String description = truncate(text(pr.get("body")), 10000);
    Timestamp updatedAt = timestamp(pr.get("updated_at"));
    int insertedCount =
        db.update(
            "INSERT IGNORE INTO"
                + " pull_requests(title,description,repository,source_branch,target_branch,created_by,team_id,status,priority,complexity,deadline,source_provider,source_repo_id,external_id,external_url,external_author,external_state,external_created_at,external_updated_at,is_draft,changed_files,additions,deletions,last_activity)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,NULL,'GITHUB',?,?,?,?,?,?,?,?,?,?,?,COALESCE(?,CURRENT_TIMESTAMP))",
            title,
            description,
            text(repo.get("full_name")),
            branch(head),
            branch(base),
            connection.get("created_by"),
            connection.get("team_id"),
            internalStatus,
            priority(pr),
            2,
            repoId,
            number,
            text(pr.get("html_url")),
            text(user.get("login")),
            externalState,
            timestamp(pr.get("created_at")),
            updatedAt,
            Boolean.TRUE.equals(pr.get("draft")),
            integer(pr.get("changed_files")),
            integer(pr.get("additions")),
            integer(pr.get("deletions")),
            updatedAt);
    db.update(
        "UPDATE pull_requests SET"
            + " title=?,description=?,source_branch=?,target_branch=?,external_url=?,external_author=?,external_state=?,external_created_at=?,external_updated_at=?,is_draft=?,changed_files=?,additions=?,deletions=?,priority=?,last_activity=GREATEST(last_activity,COALESCE(?,last_activity)),status=CASE"
            + " WHEN ?='CLOSED' AND status IN ('PENDING_ASSIGNMENT','ASSIGNED','IN_REVIEW') THEN"
            + " 'CLOSED' WHEN ?='OPEN' AND status='CLOSED' THEN 'PENDING_ASSIGNMENT' ELSE status"
            + " END WHERE source_repo_id=? AND external_id=?",
        title,
        description,
        branch(head),
        branch(base),
        text(pr.get("html_url")),
        text(user.get("login")),
        externalState,
        timestamp(pr.get("created_at")),
        updatedAt,
        Boolean.TRUE.equals(pr.get("draft")),
        integer(pr.get("changed_files")),
        integer(pr.get("additions")),
        integer(pr.get("deletions")),
        priority(pr),
        updatedAt,
        externalState,
        externalState,
        repoId,
        number);
    // INSERT IGNORE inserts the row before the update above. A matching history row is created only
    // once.
    if (insertedCount > 0) {
      var inserted =
          db.queryForList(
              "SELECT id FROM pull_requests WHERE source_repo_id=? AND external_id=?",
              repoId,
              number);
      if (!inserted.isEmpty()) {
        long prId = number(inserted.get(0).get("id"));
        db.update(
            "INSERT IGNORE INTO review_history(pr_id,actor_id,event_type,description)"
                + " VALUES(?,?,'PR_IMPORTED',?)",
            prId,
            connection.get("created_by"),
            "Imported from GitHub: " + text(pr.get("html_url")));
        db.update(
            "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,detail)"
                + " VALUES(?,'PR_IMPORTED','PULL_REQUEST',?,?)",
            connection.get("created_by"),
            prId,
            truncate(text(pr.get("html_url")), 500));
        return true;
      }
    }
    return false;
  }

  private Map<String, Object> ownedConnection(
      long id, long actorId, boolean admin, Long actorTeamId) {
    var rows = db.queryForList("SELECT * FROM scm_connections WHERE id=?", id);
    if (rows.isEmpty())
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "GitHub connection not found");
    var c = rows.get(0);
    if (!admin && (actorTeamId == null || number(c.get("team_id")) != actorTeamId))
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "This connection belongs to another team");
    if (!Boolean.TRUE.equals(c.get("active")))
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Reconnect this GitHub account before using it");
    return c;
  }

  private Map<String, Object> connection(long id) {
    return db.queryForMap(
        "SELECT c.id,c.provider,c.account_login AS accountLogin,c.team_id AS teamId,t.name AS"
            + " teamName,c.active,c.last_synced_at AS lastSyncedAt,c.last_sync_status AS"
            + " lastSyncStatus,c.last_sync_error AS lastSyncError,c.created_at AS createdAt FROM"
            + " scm_connections c JOIN teams t ON t.id=c.team_id WHERE c.id=?",
        id);
  }

  private <T> T githubGet(String token, String path, ParameterizedTypeReference<T> type) {
    try {
      return client.get().uri(path).headers(h -> h.setBearerAuth(token)).retrieve().body(type);
    } catch (RestClientResponseException e) {
      int code = e.getStatusCode().value();
      String detail =
          code == 401
              ? "GitHub rejected the token. Check it and reconnect."
              : code == 403
                  ? "GitHub denied access or rate-limited this token. Check repository access and"
                        + " try again later."
                  : code == 404
                      ? "GitHub could not find a repository available to this account."
                      : "GitHub API returned HTTP " + code + ".";
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, detail);
    } catch (org.springframework.web.client.ResourceAccessException e) {
      throw new ResponseStatusException(
          HttpStatus.BAD_GATEWAY, "Could not reach GitHub. Check network access and try again.");
    }
  }

  private static String priority(Map<String, Object> pr) {
    Object raw = pr.get("labels");
    String labels =
        raw instanceof List<?> values
            ? values.stream()
                .map(GitHubIntegrationService::asMap)
                .map(x -> text(x.get("name")).toLowerCase(Locale.ROOT))
                .reduce("", (a, b) -> a + " " + b)
            : "";
    if (labels.matches("(?s).*\\b(critical|blocker|p0|sev0)\\b.*")) return "CRITICAL";
    if (labels.matches("(?s).*\\b(high|urgent|p1|sev1)\\b.*")) return "HIGH";
    if (labels.matches("(?s).*\\b(low|p3|sev3)\\b.*")) return "LOW";
    return "MEDIUM";
  }

  private static String branch(Map<String, Object> branch) {
    return truncate(defaultText(branch.get("ref"), "unknown"), 180);
  }

  private static String encodeSegment(String value) {
    return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8)
        .replace("+", "%20");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asMap(Object value) {
    return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
  }

  private static long number(Object value) {
    return value instanceof Number n ? n.longValue() : parseLong(value);
  }

  private static long parseLong(Object value) {
    try {
      return Long.parseLong(text(value));
    } catch (Exception e) {
      return 0;
    }
  }

  private static int integer(Object value) {
    return value instanceof Number n ? Math.max(0, n.intValue()) : 0;
  }

  private static Timestamp timestamp(Object value) {
    try {
      return Timestamp.from(Instant.parse(text(value)));
    } catch (Exception e) {
      return null;
    }
  }

  private static String text(Object value) {
    return value == null ? "" : String.valueOf(value);
  }

  private static String defaultText(Object value, String fallback) {
    String text = text(value);
    return text.isBlank() ? fallback : text;
  }

  private static String truncate(String value, int max) {
    if (value == null) return "";
    return value.length() <= max ? value : value.substring(0, max);
  }

  private static String safeDiagnostic(RuntimeException e) {
    if (e instanceof ResponseStatusException r)
      return r.getReason() == null ? "Sync failed" : r.getReason();
    return "Sync failed. Reconnect the account or retry later.";
  }
}
