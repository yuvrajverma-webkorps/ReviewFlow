package com.reviewflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GitHubIntegrationServiceTest {
  @Test
  void syncImportsPullRequestsWithoutExposingTheSavedCredential() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    GitHubTokenVault vault =
        new GitHubTokenVault("a sufficiently long test jwt signing secret for reviewflow");
    String token = "github_pat_super_secret_test_token";
    String encryptedToken = vault.encrypt(token);
    assertFalse(encryptedToken.contains(token));

    RestClient.Builder builder = RestClient.builder();
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    server
        .expect(
            requestTo(
                "https://api.github.com/repos/acme/platform/pulls?state=all&sort=updated&direction=desc&per_page=100&page=1"))
        .andExpect(header("Authorization", "Bearer " + token))
        .andRespond(
            withSuccess(
                """
[{"number":14,"title":"Fix request timeout","body":"A sample repository PR","state":"open","draft":true,
  "html_url":"https://github.com/acme/platform/pull/14","created_at":"2026-12-01T10:00:00Z","updated_at":"2026-12-10T10:00:00Z",
  "user":{"login":"review-author"},"head":{"ref":"feature/timeout"},"base":{"ref":"main"},
  "labels":[{"name":"p1"}],"changed_files":8,"additions":60,"deletions":12}]
""",
                org.springframework.http.MediaType.APPLICATION_JSON));

    Map<String, Object> connection = new HashMap<>();
    connection.put("id", 9L);
    connection.put("team_id", 2L);
    connection.put("created_by", 7L);
    connection.put("active", true);
    connection.put("token_ciphertext", encryptedToken);
    Map<String, Object> repo = new HashMap<>();
    repo.put("id", 31L);
    repo.put("connection_id", 9L);
    repo.put("owner_login", "acme");
    repo.put("repository_name", "platform");
    repo.put("full_name", "acme/platform");
    repo.put("selected", true);
    when(db.queryForList(contains("SELECT * FROM scm_connections WHERE id=?"), any(Object[].class)))
        .thenReturn(List.of(connection));
    when(db.queryForList(
            contains("SELECT * FROM scm_repositories WHERE connection_id=?"), any(Object[].class)))
        .thenReturn(List.of(repo));
    when(db.queryForList(
            contains("SELECT id FROM pull_requests WHERE source_repo_id=? AND external_id=?"),
            any(Object[].class)))
        .thenReturn(List.of(Map.of("id", 88L)));
    when(db.update(any(String.class), any(Object[].class))).thenReturn(1);
    when(db.update(contains("INSERT IGNORE INTO pull_requests"), any(Object[].class)))
        .thenReturn(1);

    GitHubIntegrationService service = new GitHubIntegrationService(db, builder, vault, null);
    Map<String, Object> result = service.syncNow(9L, 7L, false, 2L);

    assertEquals("OK", result.get("status"));
    assertEquals(1, result.get("imported"));
    assertEquals(0, result.get("updated"));
    assertFalse(result.toString().contains(token));
    server.verify();
  }
}
