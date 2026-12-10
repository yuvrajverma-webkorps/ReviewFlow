package com.reviewflow;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "REVIEWFLOW_IT_JDBC_URL", matches = "^jdbc:mysql:.+$")
class MySqlMigrationIntegrationTest {
  @Autowired JdbcTemplate db;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @MockBean LoginRateLimiter loginRateLimiter;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", () -> System.getenv("REVIEWFLOW_IT_JDBC_URL"));
    registry.add(
        "spring.datasource.username",
        () -> System.getenv().getOrDefault("REVIEWFLOW_IT_JDBC_USERNAME", "reviewflow"));
    registry.add(
        "spring.datasource.password",
        () -> System.getenv().getOrDefault("REVIEWFLOW_IT_JDBC_PASSWORD", "reviewflow-local"));
    registry.add(
        "application.security.jwt.secret-key",
        () -> "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
    registry.add(
        "application.integrations.github-token-encryption-key",
        () -> "test-only-github-token-encryption-key");
    registry.add("application.security.password-reset.expose-token", () -> "true");
    registry.add(
        "spring.data.redis.host",
        () -> System.getenv().getOrDefault("REVIEWFLOW_IT_REDIS_HOST", "localhost"));
  }

  @Test
  void flywayCreatesAllDomainIdentityAndIntegrationTables() {
    Integer count =
        db.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND"
                + " table_name IN"
                + " ('teams','users','pull_requests','review_assignments','roles','permissions','role_permissions','refresh_tokens','access_tokens','password_reset_tokens','login_audit_events','sla_policies','sla_events','stale_events','audit_logs','scm_connections','scm_repositories')",
            Integer.class);
    assertTrue(
        count != null && count == 17,
        "Flyway should create the review, identity, and SCM integration schema");
  }

  @Test
  void identityPermissionsAndSlaPoliciesAreSeeded() {
    Integer roles = db.queryForObject("SELECT COUNT(*) FROM roles", Integer.class);
    Integer permissions = db.queryForObject("SELECT COUNT(*) FROM permissions", Integer.class);
    Integer sla = db.queryForObject("SELECT COUNT(*) FROM sla_policies", Integer.class);
    Integer scmPermission =
        db.queryForObject(
            "SELECT COUNT(*) FROM role_permissions WHERE permission_name='SCM_MANAGE' AND role_name"
                + " IN ('ADMIN','TEAM_LEAD')",
            Integer.class);
    Integer migrations =
        db.queryForObject(
            "SELECT COUNT(*) FROM flyway_schema_history WHERE success=1", Integer.class);
    assertTrue(roles != null && roles >= 3);
    assertTrue(permissions != null && permissions >= 20);
    assertTrue(sla != null && sla == 4);
    assertTrue(
        scmPermission != null && scmPermission == 2,
        "Admins and team leads should receive GitHub integration access");
    assertTrue(
        migrations != null && migrations == 4, "All four Flyway migrations should be applied");
  }

  @Test
  void authenticatedRoleScopedScreensAndGitHubPermissionsWork() throws Exception {
    Cookie admin = login("admin@reviewflow.local");
    Cookie lead = login("lead@reviewflow.local");
    Cookie developer = login("sam.rivera@reviewflow.local");

    mvc.perform(get("/api/v1/auth/me").cookie(lead))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("TEAM_LEAD"));
    mvc.perform(get("/api/v1/teams").cookie(admin)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/teams").cookie(lead)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/users").cookie(admin)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/pull-requests?provider=MANUAL&page=0&size=10").cookie(lead))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/assignments").cookie(developer)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/workload").cookie(developer)).andExpect(status().isOk());
    mvc.perform(
            post("/api/v1/simulation/assignments")
                .cookie(developer)
                .with(csrf())
                .contentType("application/json")
                .content("{\"prIds\":[1]}"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/sla/policies").cookie(lead)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/sla/overview").cookie(lead)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/sla/violations").cookie(lead)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/stale").cookie(lead)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/notifications").cookie(developer)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/notifications/unread-count").cookie(developer))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/history").cookie(lead)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/analytics/overview").cookie(lead)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/analytics/trends").cookie(lead)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/admin/audit").cookie(admin)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/admin/audit").cookie(lead)).andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/integrations/github/connections").cookie(lead))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/integrations/github/connections").cookie(developer))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/integrations/github/connections?teamId=2").cookie(lead))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/integrations/github/repository-health").cookie(lead))
        .andExpect(status().isOk());
    mvc.perform(
            post("/api/v1/integrations/github/connections")
                .cookie(lead)
                .with(csrf())
                .contentType("application/json")
                .content("{\"token\":\"\",\"teamId\":1}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/api/v1/integrations/github/connections")
                .cookie(lead)
                .with(csrf())
                .contentType("application/json")
                .content("{\"token\":\"unused-test-token\",\"teamId\":2}"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/integrations/github/connections/999999/repositories").cookie(admin))
        .andExpect(status().isNotFound());
    mvc.perform(
            post("/api/v1/integrations/github/connections/999999/sync").cookie(admin).with(csrf()))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/pull-requests")).andExpect(status().isUnauthorized());
    mvc.perform(
            post("/api/v1/pull-requests")
                .cookie(lead)
                .contentType("application/json")
                .content("{\"title\":\"blocked by csrf\"}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void teamUserPullRequestAssignmentAndNotificationActionsWork() throws Exception {
    Cookie admin = login("admin@reviewflow.local");
    Cookie lead = login("lead@reviewflow.local");
    Cookie developer = login("sam.rivera@reviewflow.local");
    String unique = UUID.randomUUID().toString().substring(0, 8);

    JsonNode team = create("/api/v1/teams", admin, "{\"name\":\"Verify-" + unique + "\"}");
    mvc.perform(
            put("/api/v1/teams/" + team.get("id").asLong())
                .cookie(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"name\":\"Verify-Renamed-" + unique + "\"}"))
        .andExpect(status().isOk());

    String email = "verify." + unique + "@reviewflow.local";
    JsonNode user =
        create(
            "/api/v1/users",
            admin,
            "{\"name\":\"Verify User\",\"email\":\""
                + email
                + "\",\"password\":\"ReviewFlow-Test!2026\",\"role\":\"DEVELOPER\",\"teamId\":1,\"expertise\":3,\"maxReviews\":4}");
    long userId = user.get("id").asLong();
    mvc.perform(get("/api/v1/users/" + userId + "/skills").cookie(admin))
        .andExpect(status().isOk());
    mvc.perform(
            put("/api/v1/users/" + userId + "/skills")
                .cookie(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"skills\":[{\"name\":\"Java\",\"level\":4}]}"))
        .andExpect(status().isOk());
    mvc.perform(
            put("/api/v1/users/" + userId + "/availability")
                .cookie(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"available\":false}"))
        .andExpect(status().isOk());
    mvc.perform(
            put("/api/v1/users/" + userId)
                .cookie(admin)
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"name\":\"Verify User Updated\",\"email\":\""
                        + email
                        + "\",\"role\":\"DEVELOPER\",\"teamId\":1,\"expertise\":4,\"maxReviews\":5}"))
        .andExpect(status().isOk());

    long prId = createPullRequest(lead, "Lifecycle test " + unique);
    mvc.perform(get("/api/v1/pull-requests/" + prId).cookie(lead)).andExpect(status().isOk());
    mvc.perform(
            get("/api/v1/pull-requests?provider=MANUAL&repository=reviewflow&page=0&size=20")
                .cookie(lead))
        .andExpect(status().isOk());
    mvc.perform(post("/api/v1/assignments/recommend/" + prId).cookie(lead).with(csrf()))
        .andExpect(status().isOk());
    mvc.perform(
            post("/api/v1/simulation/assignments")
                .cookie(lead)
                .with(csrf())
                .contentType("application/json")
                .content("{\"prIds\":[" + prId + "]}"))
        .andExpect(status().isOk());
    long reviewerId =
        db.queryForObject(
            "SELECT id FROM users WHERE email='sam.rivera@reviewflow.local'", Long.class);
    mvc.perform(
            post("/api/v1/assignments/assign")
                .cookie(lead)
                .with(csrf())
                .contentType("application/json")
                .content("{\"prId\":" + prId + ",\"reviewerId\":" + reviewerId + "}"))
        .andExpect(status().isOk());
    long assignmentId =
        db.queryForObject(
            "SELECT id FROM review_assignments WHERE pr_id=? AND reviewer_id=?",
            Long.class,
            prId,
            reviewerId);
    mvc.perform(
            post("/api/v1/assignments/" + assignmentId + "/accept").cookie(developer).with(csrf()))
        .andExpect(status().isOk());
    mvc.perform(
            post("/api/v1/pull-requests/" + prId + "/comments")
                .cookie(developer)
                .with(csrf())
                .contentType("application/json")
                .content("{\"body\":\"Integration test comment\"}"))
        .andExpect(status().isOk());
    mvc.perform(
            post("/api/v1/assignments/" + assignmentId + "/start").cookie(developer).with(csrf()))
        .andExpect(status().isOk());
    mvc.perform(
            post("/api/v1/assignments/" + assignmentId + "/complete")
                .cookie(developer)
                .with(csrf()))
        .andExpect(status().isOk());
    mvc.perform(
            post("/api/v1/pull-requests/" + prId + "/decision")
                .cookie(lead)
                .with(csrf())
                .contentType("application/json")
                .content("{\"status\":\"APPROVED\"}"))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/history?prId=" + prId).cookie(lead)).andExpect(status().isOk());

    long cancelPr = createPullRequest(lead, "Cancel test " + unique);
    mvc.perform(post("/api/v1/pull-requests/" + cancelPr + "/cancel").cookie(lead).with(csrf()))
        .andExpect(status().isOk());

    mvc.perform(patch("/api/v1/notifications/read-all").cookie(developer).with(csrf()))
        .andExpect(status().isOk());
    mvc.perform(
            put("/api/v1/sla/policies/MEDIUM")
                .cookie(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"targetHours\":36}"))
        .andExpect(status().isOk());
    mvc.perform(
            put("/api/v1/sla/policies/MEDIUM")
                .cookie(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"targetHours\":24}"))
        .andExpect(status().isOk());
    mvc.perform(
            put("/api/v1/users/" + userId + "/availability")
                .cookie(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"available\":true}"))
        .andExpect(status().isOk());
    mvc.perform(
            put("/api/v1/users/" + userId + "/active")
                .cookie(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"active\":false}"))
        .andExpect(status().isOk());
  }

  @Test
  void csrfRefreshReplayLogoutAndPasswordRecoveryWork() throws Exception {
    mvc.perform(get("/api/v1/auth/csrf"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.token").isNotEmpty());
    mvc.perform(
            post("/api/v1/auth/login")
                .with(csrf())
                .contentType("application/json")
                .content("{\"email\":\"admin@reviewflow.local\",\"password\":\"wrong-password\"}"))
        .andExpect(status().isUnauthorized());

    MvcResult original =
        mvc.perform(
                post("/api/v1/auth/login")
                    .with(csrf())
                    .contentType("application/json")
                    .content(
                        "{\"email\":\"sam.rivera@reviewflow.local\",\"password\":\"ReviewFlow!2026\"}"))
            .andExpect(status().isOk())
            .andReturn();
    Cookie oldAccess = original.getResponse().getCookie("REVIEWFLOW_TOKEN");
    Cookie oldRefresh = original.getResponse().getCookie("REVIEWFLOW_REFRESH");
    MvcResult refreshed =
        mvc.perform(post("/api/v1/auth/refresh").cookie(oldRefresh).with(csrf()))
            .andExpect(status().isOk())
            .andReturn();
    Cookie newAccess = refreshed.getResponse().getCookie("REVIEWFLOW_TOKEN");
    Cookie newRefresh = refreshed.getResponse().getCookie("REVIEWFLOW_REFRESH");
    assertTrue(
        newRefresh != null && !newRefresh.getValue().equals(oldRefresh.getValue()),
        "Refresh tokens must rotate");
    mvc.perform(get("/api/v1/auth/me").cookie(newAccess)).andExpect(status().isOk());
    mvc.perform(post("/api/v1/auth/refresh").cookie(oldRefresh).with(csrf()))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/auth/me").cookie(newAccess)).andExpect(status().isUnauthorized());

    MvcResult session =
        mvc.perform(
                post("/api/v1/auth/login")
                    .with(csrf())
                    .contentType("application/json")
                    .content(
                        "{\"email\":\"lead@reviewflow.local\",\"password\":\"ReviewFlow!2026\"}"))
            .andExpect(status().isOk())
            .andReturn();
    Cookie access = session.getResponse().getCookie("REVIEWFLOW_TOKEN");
    Cookie refresh = session.getResponse().getCookie("REVIEWFLOW_REFRESH");
    mvc.perform(post("/api/v1/auth/logout").cookie(access, refresh).with(csrf()))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/v1/auth/me").cookie(access)).andExpect(status().isUnauthorized());

    MvcResult forgot =
        mvc.perform(
                post("/api/v1/auth/forgot-password")
                    .with(csrf())
                    .contentType("application/json")
                    .content("{\"email\":\"admin@reviewflow.local\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.developmentOnlyResetToken").isNotEmpty())
            .andReturn();
    String resetToken =
        json.readTree(forgot.getResponse().getContentAsString())
            .get("developmentOnlyResetToken")
            .asText();
    mvc.perform(
            post("/api/v1/auth/reset-password")
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"token\":\"" + resetToken + "\",\"password\":\"Reset-Test-Pass!2026\"}"))
        .andExpect(status().isOk());
    MvcResult afterReset =
        mvc.perform(
                post("/api/v1/auth/login")
                    .with(csrf())
                    .contentType("application/json")
                    .content(
                        "{\"email\":\"admin@reviewflow.local\",\"password\":\"Reset-Test-Pass!2026\"}"))
            .andExpect(status().isOk())
            .andReturn();
    Cookie resetAccess = afterReset.getResponse().getCookie("REVIEWFLOW_TOKEN");
    mvc.perform(
            post("/api/v1/auth/change-password")
                .cookie(resetAccess)
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"currentPassword\":\"Reset-Test-Pass!2026\",\"newPassword\":\"Changed-Test-Pass!2026\"}"))
        .andExpect(status().isNoContent());
    mvc.perform(
            post("/api/v1/auth/login")
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"email\":\"admin@reviewflow.local\",\"password\":\"Reset-Test-Pass!2026\"}"))
        .andExpect(status().isUnauthorized());
    MvcResult finalLogin =
        mvc.perform(
                post("/api/v1/auth/login")
                    .with(csrf())
                    .contentType("application/json")
                    .content(
                        "{\"email\":\"admin@reviewflow.local\",\"password\":\"Changed-Test-Pass!2026\"}"))
            .andExpect(status().isOk())
            .andReturn();
    mvc.perform(
            post("/api/v1/auth/change-password")
                .cookie(finalLogin.getResponse().getCookie("REVIEWFLOW_TOKEN"))
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"currentPassword\":\"Changed-Test-Pass!2026\",\"newPassword\":\"ReviewFlow!2026\"}"))
        .andExpect(status().isNoContent());
    mvc.perform(
            post("/api/v1/auth/reset-password")
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"token\":\"" + resetToken + "\",\"password\":\"Again-Test-Pass!2026\"}"))
        .andExpect(status().isBadRequest());
  }

  private Cookie login(String email) throws Exception {
    MvcResult result =
        mvc.perform(
                post("/api/v1/auth/login")
                    .with(csrf())
                    .contentType("application/json")
                    .content("{\"email\":\"" + email + "\",\"password\":\"ReviewFlow!2026\"}"))
            .andExpect(status().isOk())
            .andReturn();
    Cookie access = result.getResponse().getCookie("REVIEWFLOW_TOKEN");
    assertTrue(access != null, "Login should issue the HttpOnly access cookie");
    return access;
  }

  private JsonNode create(String path, Cookie actor, String body) throws Exception {
    MvcResult result =
        mvc.perform(
                post(path).cookie(actor).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isOk())
            .andReturn();
    return json.readTree(result.getResponse().getContentAsString());
  }

  private long createPullRequest(Cookie actor, String title) throws Exception {
    JsonNode pr =
        create(
            "/api/v1/pull-requests",
            actor,
            "{\"title\":\""
                + title
                + "\",\"description\":\"Integration"
                + " test\",\"repository\":\"reviewflow/api\",\"sourceBranch\":\"feature/verify\",\"targetBranch\":\"main\",\"skills\":[\"Java\"],\"priority\":\"MEDIUM\",\"complexity\":2}");
    return pr.get("id").asLong();
  }
}
