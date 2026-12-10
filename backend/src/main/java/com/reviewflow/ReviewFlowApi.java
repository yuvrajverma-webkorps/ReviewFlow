package com.reviewflow;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Validated
@RequestMapping("/api/v1")
public class ReviewFlowApi {
  private final JdbcTemplate db;
  private final PasswordEncoder passwords;
  private final AuthService auth;
  private final WorkloadCacheService workloadCache;

  public ReviewFlowApi(
      JdbcTemplate db,
      PasswordEncoder passwords,
      AuthService auth,
      WorkloadCacheService workloadCache) {
    this.db = db;
    this.passwords = passwords;
    this.auth = auth;
    this.workloadCache = workloadCache;
  }

  @GetMapping("/teams")
  @PreAuthorize("hasAuthority('PERM_TEAM_READ')")
  public List<Map<String, Object>> teams(Authentication a) {
    if (isAdmin(a))
      return db.queryForList(
          "SELECT t.id,t.name,COUNT(u.id) AS members FROM teams t LEFT JOIN users u ON"
              + " u.team_id=t.id AND u.active=1 GROUP BY t.id ORDER BY t.name");
    Long team = current(a).teamId();
    return team == null
        ? List.of()
        : db.queryForList(
            "SELECT t.id,t.name,COUNT(u.id) AS members FROM teams t LEFT JOIN users u ON"
                + " u.team_id=t.id AND u.active=1 WHERE t.id=? GROUP BY t.id",
            team);
  }

  @PostMapping("/teams")
  @PreAuthorize("hasAuthority('PERM_TEAM_ADMIN')")
  @Transactional
  public Map<String, Object> createTeam(@Valid @RequestBody Team body, Authentication a) {
    db.update("INSERT INTO teams(name) VALUES(?)", body.name());
    Long id = db.queryForObject("SELECT id FROM teams WHERE name=?", Long.class, body.name());
    db.update(
        "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,detail)"
            + " VALUES(?,'TEAM_CREATED','TEAM',?,?)",
        uid(a),
        id,
        body.name());
    return one("SELECT id,name FROM teams WHERE id=?", id);
  }

  @PutMapping("/teams/{id}")
  @PreAuthorize("hasAuthority('PERM_TEAM_ADMIN')")
  @Transactional
  public Map<String, Object> updateTeam(
      @PathVariable long id, @Valid @RequestBody Team body, Authentication a) {
    one("SELECT id FROM teams WHERE id=?", id);
    db.update("UPDATE teams SET name=? WHERE id=?", body.name(), id);
    db.update(
        "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,detail)"
            + " VALUES(?,'TEAM_UPDATED','TEAM',?,?)",
        uid(a),
        id,
        body.name());
    return one("SELECT id,name FROM teams WHERE id=?", id);
  }

  @GetMapping("/users")
  @PreAuthorize("hasAuthority('PERM_TEAM_READ')")
  public List<Map<String, Object>> users(
      @RequestParam(required = false) Long teamId, Authentication a) {
    if (isAdmin(a))
      return teamId == null
          ? db.queryForList(
              "SELECT u.id,u.name,u.email,u.role,u.team_id AS teamId,u.expertise,u.max_reviews AS"
                  + " maxReviews,u.available FROM users u WHERE u.active=1 ORDER BY u.name")
          : db.queryForList(
              "SELECT u.id,u.name,u.email,u.role,u.team_id AS teamId,u.expertise,u.max_reviews AS"
                  + " maxReviews,u.available FROM users u WHERE u.active=1 AND u.team_id=? ORDER BY"
                  + " u.name",
              teamId);
    Long own = current(a).teamId();
    if (teamId != null && !Objects.equals(own, teamId)) forbidden();
    return own == null
        ? List.of()
        : db.queryForList(
            "SELECT u.id,u.name,u.email,u.role,u.team_id AS teamId,u.expertise,u.max_reviews AS"
                + " maxReviews,u.available FROM users u WHERE u.active=1 AND u.team_id=? ORDER BY"
                + " u.name",
            own);
  }

  @PostMapping("/users")
  @PreAuthorize("hasAuthority('PERM_USER_ADMIN')")
  @Transactional
  public Map<String, Object> createUser(@Valid @RequestBody NewUser b, Authentication a) {
    if (b.teamId() != null) one("SELECT id FROM teams WHERE id=?", b.teamId());
    String email = b.email().trim().toLowerCase(Locale.ROOT);
    db.update(
        "INSERT INTO users(name,email,password_hash,role,team_id,expertise,max_reviews)"
            + " VALUES(?,?,?,?,?,?,?)",
        b.name().trim(),
        email,
        passwords.encode(b.password()),
        b.role(),
        b.teamId(),
        b.expertise(),
        b.maxReviews());
    Long id = db.queryForObject("SELECT id FROM users WHERE email=?", Long.class, email);
    db.update(
        "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,detail)"
            + " VALUES(?,'USER_CREATED','USER',?,?)",
        uid(a),
        id,
        email);
    invalidateWorkloadAfterCommit();
    return one("SELECT id,name,email,role,team_id AS teamId FROM users WHERE id=?", id);
  }

  @PutMapping("/users/{id}")
  @PreAuthorize("hasAuthority('PERM_USER_ADMIN')")
  @Transactional
  public Map<String, Object> updateUser(
      @PathVariable long id, @Valid @RequestBody UserUpdate b, Authentication a) {
    if (id == uid(a))
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Manage another administrator to change your own role or team");
    var old = one("SELECT role,team_id FROM users WHERE id=? AND active=1 FOR UPDATE", id);
    Integer active =
        db.queryForObject(
            "SELECT COUNT(*) FROM review_assignments WHERE reviewer_id=? AND status IN"
                + " ('ASSIGNED','ACCEPTED','IN_REVIEW')",
            Integer.class,
            id);
    if (active > 0
        && (!"DEVELOPER".equals(b.role())
            || !Objects.equals(number(old.get("team_id")), b.teamId())))
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "Reassign open reviews before changing this reviewer’s role or team");
    if (b.teamId() != null) one("SELECT id FROM teams WHERE id=?", b.teamId());
    if (active > b.maxReviews())
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Capacity cannot be lower than the active assignment count");
    String email = b.email().trim().toLowerCase(Locale.ROOT);
    db.update(
        "UPDATE users SET name=?,email=?,role=?,team_id=?,expertise=?,max_reviews=? WHERE id=?",
        b.name().trim(),
        email,
        b.role(),
        b.teamId(),
        b.expertise(),
        b.maxReviews(),
        id);
    db.update(
        "UPDATE refresh_tokens SET revoked_at=COALESCE(revoked_at,CURRENT_TIMESTAMP) WHERE"
            + " user_id=?",
        id);
    db.update(
        "UPDATE access_tokens SET revoked_at=COALESCE(revoked_at,CURRENT_TIMESTAMP) WHERE"
            + " user_id=?",
        id);
    db.update(
        "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,detail)"
            + " VALUES(?,'USER_UPDATED','USER',?,?)",
        uid(a),
        id,
        email);
    invalidateWorkloadAfterCommit();
    return one(
        "SELECT id,name,email,role,team_id AS teamId,expertise,max_reviews AS maxReviews FROM users"
            + " WHERE id=?",
        id);
  }

  @GetMapping("/users/{id}/skills")
  @PreAuthorize("hasAuthority('PERM_TEAM_READ')")
  public List<Map<String, Object>> userSkills(@PathVariable long id, Authentication a) {
    var target = one("SELECT team_id FROM users WHERE id=? AND active=1", id);
    if (!isAdmin(a) && id != uid(a)) requireTeam(number(target.get("team_id")), a);
    return db.queryForList(
        "SELECT s.name,ds.level FROM developer_skills ds JOIN skills s ON s.id=ds.skill_id WHERE"
            + " ds.user_id=? ORDER BY s.name",
        id);
  }

  @PutMapping("/users/{id}/active")
  @PreAuthorize("hasAuthority('PERM_USER_ADMIN')")
  @Transactional
  public Map<String, Object> setUserActive(
      @PathVariable long id, @RequestBody Active body, Authentication a) {
    if (id == uid(a) && !body.active())
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "You cannot deactivate your own account");
    var u = one("SELECT name FROM users WHERE id=?", id);
    if (!body.active()) {
      Integer open =
          db.queryForObject(
              "SELECT COUNT(*) FROM review_assignments WHERE reviewer_id=? AND status IN"
                  + " ('ASSIGNED','ACCEPTED','IN_REVIEW')",
              Integer.class,
              id);
      if (open != null && open > 0)
        throw new ResponseStatusException(
            HttpStatus.CONFLICT, "Reassign open reviews before deactivating this account");
    }
    db.update("UPDATE users SET active=? WHERE id=?", body.active(), id);
    if (!body.active()) {
      db.update(
          "UPDATE refresh_tokens SET revoked_at=COALESCE(revoked_at,CURRENT_TIMESTAMP) WHERE"
              + " user_id=?",
          id);
      db.update(
          "UPDATE access_tokens SET revoked_at=COALESCE(revoked_at,CURRENT_TIMESTAMP) WHERE"
              + " user_id=?",
          id);
    }
    db.update(
        "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,detail) VALUES(?,?,"
            + " 'USER',?,?)",
        uid(a),
        body.active() ? "USER_ACTIVATED" : "USER_DEACTIVATED",
        id,
        u.get("name"));
    invalidateWorkloadAfterCommit();
    return Map.of("id", id, "active", body.active());
  }

  @GetMapping("/admin/audit")
  @PreAuthorize("hasAuthority('PERM_AUDIT_READ_ALL')")
  public List<Map<String, Object>> audit(
      @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
    return db.queryForList(
        "SELECT l.*,u.name AS actor FROM audit_logs l LEFT JOIN users u ON u.id=l.actor_id ORDER BY"
            + " l.created_at DESC LIMIT ?",
        limit);
  }

  @PutMapping("/users/{id}/availability")
  @PreAuthorize("hasAuthority('PERM_PROFILE_SELF') or hasAuthority('PERM_USER_ADMIN')")
  public Map<String, Object> availability(
      @PathVariable long id, @RequestBody Availability b, Authentication a) {
    if (!isAdmin(a) && id != uid(a)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    db.update("UPDATE users SET available=? WHERE id=?", b.available(), id);
    invalidateWorkloadAfterCommit();
    return one("SELECT id,name,available FROM users WHERE id=?", id);
  }

  @PutMapping("/users/{id}/skills")
  @PreAuthorize("hasAuthority('PERM_PROFILE_SELF') or hasAuthority('PERM_SKILL_ADMIN')")
  @Transactional
  public Map<String, Object> skills(
      @PathVariable long id, @Valid @RequestBody SkillUpdate b, Authentication a) {
    if (!isAdmin(a) && id != uid(a)) {
      var target = one("SELECT team_id FROM users WHERE id=?", id);
      requireTeam(number(target.get("team_id")), a);
    }
    db.update("DELETE FROM developer_skills WHERE user_id=?", id);
    for (var s : b.skills()) {
      db.update(
          "INSERT INTO skills(name) VALUES(?) ON DUPLICATE KEY UPDATE name=VALUES(name)", s.name());
      long sid = db.queryForObject("SELECT id FROM skills WHERE name=?", Long.class, s.name());
      db.update(
          "INSERT INTO developer_skills(user_id,skill_id,level) VALUES(?,?,?)", id, sid, s.level());
    }
    return Map.of("userId", id, "skills", b.skills());
  }

  @GetMapping("/pull-requests")
  public List<Map<String, Object>> prs(
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Long teamId,
      @RequestParam(required = false) LocalDate from,
      @RequestParam(required = false) LocalDate to,
      @RequestParam(required = false) String provider,
      @RequestParam(required = false) String repository,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size,
      Authentication a) {
    if (page < 0 || page > 10000 || size < 1 || size > 200)
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Page must be non-negative and size must be from 1 to 200");
    if (from != null
        && to != null
        && (from.isAfter(to) || java.time.temporal.ChronoUnit.DAYS.between(from, to) > 365))
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Date range must be valid and at most 366 days");
    if (provider != null
        && !provider.isBlank()
        && !Set.of("MANUAL", "GITHUB").contains(provider.toUpperCase(Locale.ROOT)))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown pull request source");
    if (repository != null && repository.length() > 255)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Repository filter is too long");
    StringBuilder sql =
        new StringBuilder(
            "SELECT p.*,COALESCE(p.external_author,u.name) AS creator FROM pull_requests p JOIN"
                + " users u ON u.id=p.created_by WHERE 1=1");
    var args = new ArrayList<Object>();
    if (isAdmin(a)) {
      if (teamId != null) {
        sql.append(" AND p.team_id=?");
        args.add(teamId);
      }
    } else if (isLead(a)) {
      Long own = current(a).teamId();
      if (teamId != null && !Objects.equals(teamId, own)) forbidden();
      sql.append(" AND p.team_id=?");
      args.add(own);
    } else {
      if (teamId != null && !Objects.equals(teamId, current(a).teamId())) forbidden();
      sql.append(
          " AND (p.created_by=? OR EXISTS(SELECT 1 FROM review_assignments ra WHERE ra.pr_id=p.id"
              + " AND ra.reviewer_id=?))");
      args.add(uid(a));
      args.add(uid(a));
    }
    if (status != null && !status.isBlank()) {
      if (!Set.of(
              "PENDING_ASSIGNMENT",
              "ASSIGNED",
              "IN_REVIEW",
              "APPROVED",
              "CHANGES_REQUESTED",
              "REJECTED",
              "CLOSED",
              "CANCELLED")
          .contains(status))
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown status");
      sql.append(" AND p.status=?");
      args.add(status);
    }
    if (provider != null && !provider.isBlank()) {
      sql.append(" AND p.source_provider=?");
      args.add(provider.toUpperCase(Locale.ROOT));
    }
    if (repository != null && !repository.isBlank()) {
      sql.append(" AND p.repository LIKE ?");
      args.add("%" + repository.trim() + "%");
    }
    if (from != null) {
      sql.append(" AND COALESCE(p.external_created_at,p.created_at)>=?");
      args.add(Timestamp.valueOf(from.atStartOfDay()));
    }
    if (to != null) {
      sql.append(" AND COALESCE(p.external_created_at,p.created_at)<?");
      args.add(Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
    }
    sql.append(
        " ORDER BY COALESCE(p.external_updated_at,p.created_at) DESC,p.id DESC LIMIT ? OFFSET ?");
    args.add(size);
    args.add((long) page * size);
    return db.queryForList(sql.toString(), args.toArray());
  }

  @GetMapping("/pull-requests/{id}")
  public Map<String, Object> pr(@PathVariable long id, Authentication a) {
    requirePrRead(id, a);
    return prDetail(id);
  }

  @PostMapping("/pull-requests")
  @PreAuthorize("hasAuthority('PERM_PR_CREATE')")
  @Transactional
  public Map<String, Object> createPr(@Valid @RequestBody NewPr b, Authentication a) {
    long id = uid(a);
    var u = one("SELECT team_id AS teamId FROM users WHERE id=?", id);
    db.update(
        "INSERT INTO"
            + " pull_requests(title,description,repository,source_branch,target_branch,created_by,team_id,status,priority,complexity,deadline)"
            + " VALUES(?,?,?,?,?,?,?,'PENDING_ASSIGNMENT',?,?,?)",
        b.title(),
        b.description(),
        b.repository(),
        b.sourceBranch(),
        b.targetBranch(),
        id,
        u.get("teamId"),
        b.priority(),
        b.complexity(),
        b.deadline() == null ? null : Timestamp.from(b.deadline()));
    long pr = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    for (String s : b.skills() == null ? List.<String>of() : b.skills()) {
      db.update("INSERT INTO skills(name) VALUES(?) ON DUPLICATE KEY UPDATE name=VALUES(name)", s);
      db.update(
          "INSERT INTO pr_skills(pr_id,skill_id) SELECT ?,id FROM skills WHERE name=?", pr, s);
    }
    event(pr, id, "PR_CREATED", "Created pull request");
    return prDetail(pr);
  }

  @PostMapping("/pull-requests/{id}/cancel")
  @Transactional
  public Map<String, Object> cancel(@PathVariable long id, Authentication a) {
    requirePrManage(id, a);
    transition(id, uid(a), Set.of("PENDING_ASSIGNMENT", "ASSIGNED", "IN_REVIEW"), "CANCELLED");
    return prDetail(id);
  }

  @PostMapping("/pull-requests/{id}/decision")
  @Transactional
  public Map<String, Object> decision(
      @PathVariable long id, @Valid @RequestBody Decision b, Authentication a) {
    String next = b.status();
    if (!Set.of("APPROVED", "CHANGES_REQUESTED", "REJECTED").contains(next))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported decision");
    long actor = uid(a);
    requirePrRead(id, a);
    if (!isAdmin(a)
        && !isLead(a)
        && db.queryForObject(
                "SELECT COUNT(*) FROM review_assignments WHERE pr_id=? AND reviewer_id=? AND"
                    + " status='COMPLETED'",
                Integer.class,
                id,
                actor)
            == 0) forbidden();
    transition(id, actor, Set.of("IN_REVIEW"), next);
    return prDetail(id);
  }

  @PostMapping("/assignments/recommend/{prId}")
  @PreAuthorize("hasAnyAuthority('PERM_ASSIGNMENT_MANAGE_TEAM','PERM_PR_READ_ALL')")
  public List<Map<String, Object>> recommend(@PathVariable long prId, Authentication a) {
    var p = one("SELECT team_id FROM pull_requests WHERE id=?", prId);
    requireTeam(number(p.get("team_id")), a);
    return recommendations(prId);
  }

  @PostMapping("/assignments/assign")
  @PreAuthorize("hasAnyAuthority('PERM_ASSIGNMENT_MANAGE_TEAM','PERM_PR_READ_ALL')")
  @Transactional
  public Map<String, Object> assign(@Valid @RequestBody Assign b, Authentication a) {
    long actor = uid(a);
    var pr = one("SELECT status,team_id FROM pull_requests WHERE id=? FOR UPDATE", b.prId());
    requireTeam(number(pr.get("team_id")), a);
    if (!Set.of("PENDING_ASSIGNMENT", "ASSIGNED").contains(pr.get("status")))
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "PR cannot be assigned in its current status");
    var user =
        one(
            "SELECT role,team_id FROM users WHERE id=? AND active=1 AND available=1 FOR UPDATE",
            b.reviewerId());
    if (!"DEVELOPER".equals(user.get("role"))
        || !Objects.equals(number(user.get("team_id")), number(pr.get("team_id"))))
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Reviewer must be an active developer in this team");
    Integer count =
        db.queryForObject(
            "SELECT COUNT(*) FROM review_assignments WHERE reviewer_id=? AND status IN"
                + " ('ASSIGNED','ACCEPTED','IN_REVIEW')",
            Integer.class,
            b.reviewerId());
    Integer cap =
        db.queryForObject(
            "SELECT max_reviews FROM users WHERE id=?", Integer.class, b.reviewerId());
    if (count >= cap)
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Reviewer is at capacity");
    Integer duplicate =
        db.queryForObject(
            "SELECT COUNT(*) FROM review_assignments WHERE pr_id=? AND reviewer_id=? AND"
                + " status<>'DECLINED'",
            Integer.class,
            b.prId(),
            b.reviewerId());
    if (duplicate > 0)
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Reviewer already assigned");
    db.update(
        "INSERT INTO review_assignments(pr_id,reviewer_id,status) VALUES(?,?,'ASSIGNED')",
        b.prId(),
        b.reviewerId());
    db.update(
        "UPDATE pull_requests SET status='ASSIGNED',last_activity=CURRENT_TIMESTAMP WHERE id=?",
        b.prId());
    event(b.prId(), actor, "REVIEWER_ASSIGNED", "Assigned reviewer #" + b.reviewerId());
    db.update(
        "INSERT INTO notifications(user_id,pr_id,kind,message) VALUES(?,?,'ASSIGNED','A pull"
            + " request was assigned to you')",
        b.reviewerId(),
        b.prId());
    return Map.of("prId", b.prId(), "reviewerId", b.reviewerId(), "status", "ASSIGNED");
  }

  @PostMapping("/assignments/{id}/accept")
  @PreAuthorize("hasAuthority('PERM_ASSIGNMENT_SELF')")
  @Transactional
  public Map<String, Object> accept(@PathVariable long id, Authentication a) {
    return assignmentStatus(id, uid(a), "ACCEPTED");
  }

  @PostMapping("/assignments/{id}/decline")
  @PreAuthorize("hasAuthority('PERM_ASSIGNMENT_SELF')")
  @Transactional
  public Map<String, Object> decline(@PathVariable long id, Authentication a) {
    return assignmentStatus(id, uid(a), "DECLINED");
  }

  @PostMapping("/assignments/{id}/start")
  @PreAuthorize("hasAuthority('PERM_ASSIGNMENT_SELF')")
  @Transactional
  public Map<String, Object> start(@PathVariable long id, Authentication a) {
    return assignmentAction(id, uid(a), "ACCEPTED", "IN_REVIEW", "started_at");
  }

  @PostMapping("/assignments/{id}/complete")
  @PreAuthorize("hasAuthority('PERM_ASSIGNMENT_SELF')")
  @Transactional
  public Map<String, Object> complete(@PathVariable long id, Authentication a) {
    return assignmentAction(id, uid(a), "IN_REVIEW", "COMPLETED", "completed_at");
  }

  @GetMapping("/assignments")
  public List<Map<String, Object>> assignments(Authentication a) {
    if (isAdmin(a))
      return db.queryForList(
          "SELECT a.*,p.title,u.name AS reviewer FROM review_assignments a JOIN pull_requests p ON"
              + " p.id=a.pr_id JOIN users u ON u.id=a.reviewer_id ORDER BY a.assigned_at DESC LIMIT"
              + " 500");
    if (isLead(a))
      return db.queryForList(
          "SELECT a.*,p.title,u.name AS reviewer FROM review_assignments a JOIN pull_requests p ON"
              + " p.id=a.pr_id JOIN users u ON u.id=a.reviewer_id WHERE p.team_id=? ORDER BY"
              + " a.assigned_at DESC LIMIT 500",
          current(a).teamId());
    return db.queryForList(
        "SELECT a.*,p.title,u.name AS reviewer FROM review_assignments a JOIN pull_requests p ON"
            + " p.id=a.pr_id JOIN users u ON u.id=a.reviewer_id WHERE a.reviewer_id=? ORDER BY"
            + " a.assigned_at DESC LIMIT 200",
        uid(a));
  }

  @GetMapping("/workload")
  @PreAuthorize(
      "hasAnyAuthority('PERM_WORKLOAD_READ_ALL','PERM_WORKLOAD_READ_TEAM','PERM_WORKLOAD_READ_SELF')")
  public List<Map<String, Object>> workload(
      @RequestParam(required = false) Long teamId, Authentication a) {
    if (isAdmin(a)) return workloadRows(teamId, null);
    if (isLead(a)) {
      Long own = current(a).teamId();
      if (teamId != null && !Objects.equals(own, teamId)) forbidden();
      return workloadRows(own, null);
    }
    return workloadRows(null, uid(a));
  }

  @GetMapping("/workload/team/{teamId}")
  @PreAuthorize("hasAnyAuthority('PERM_WORKLOAD_READ_ALL','PERM_WORKLOAD_READ_TEAM')")
  public List<Map<String, Object>> teamWorkload(@PathVariable long teamId, Authentication a) {
    requireTeam(teamId, a);
    return workloadRows(teamId, null);
  }

  @PostMapping("/simulation/assignments")
  @PreAuthorize("hasAuthority('PERM_SIMULATION_RUN')")
  public Map<String, Object> simulate(@Valid @RequestBody Simulation b, Authentication a) {
    var projected = new HashMap<Long, Integer>();
    var assignments = new ArrayList<Map<String, Object>>();
    for (Long pr : b.prIds()) {
      var prRow = one("SELECT team_id,status FROM pull_requests WHERE id=?", pr);
      requireTeam(number(prRow.get("team_id")), a);
      if (!Set.of("PENDING_ASSIGNMENT", "ASSIGNED").contains(prRow.get("status")))
        throw new ResponseStatusException(
            HttpStatus.CONFLICT, "Only open pull requests can be simulated");
      var rec = recommendations(pr);
      Map<String, Object> choice = null;
      for (var r : rec) {
        long id = ((Number) r.get("developerId")).longValue();
        int count = projected.getOrDefault(id, ((Number) r.get("currentWorkload")).intValue());
        if (count < ((Number) r.get("capacity")).intValue()) {
          choice = r;
          projected.put(id, count + 1);
          break;
        }
      }
      if (choice != null)
        assignments.add(
            Map.of(
                "prId",
                pr,
                "reviewer",
                choice.get("name"),
                "reviewerId",
                choice.get("developerId"),
                "score",
                choice.get("score")));
    }
    return Map.of(
        "assignments",
        assignments,
        "projectedWorkload",
        projected,
        "unassignedPrIds",
        b.prIds().stream()
            .filter(id -> assignments.stream().noneMatch(x -> x.get("prId").equals(id)))
            .toList());
  }

  @GetMapping("/sla/policies")
  @PreAuthorize("hasAuthority('PERM_SLA_ADMIN')")
  public List<Map<String, Object>> slaPolicies() {
    return db.queryForList(
        "SELECT priority,target_hours AS targetHours FROM sla_policies ORDER BY"
            + " FIELD(priority,'CRITICAL','HIGH','MEDIUM','LOW')");
  }

  @PutMapping("/sla/policies/{priority}")
  @PreAuthorize("hasAuthority('PERM_SLA_ADMIN')")
  @Transactional
  public Map<String, Object> updateSlaPolicy(
      @PathVariable @Pattern(regexp = "CRITICAL|HIGH|MEDIUM|LOW") String priority,
      @Valid @RequestBody SlaPolicy b,
      Authentication a) {
    int changed =
        db.update(
            "UPDATE sla_policies SET target_hours=? WHERE priority=?", b.targetHours(), priority);
    if (changed == 0)
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "SLA policy not found");
    db.update(
        "INSERT INTO audit_logs(actor_id,action,entity_type,detail)"
            + " VALUES(?,'SLA_POLICY_UPDATED','SLA_POLICY',?)",
        uid(a),
        priority + " target=" + b.targetHours() + " hours");
    return one(
        "SELECT priority,target_hours AS targetHours FROM sla_policies WHERE priority=?", priority);
  }

  @GetMapping("/sla/overview")
  @PreAuthorize("hasAnyRole('ADMIN','TEAM_LEAD')")
  public Map<String, Object> sla(Authentication a) {
    String scope = isAdmin(a) ? "" : " AND p.team_id=?";
    Object[] args = isAdmin(a) ? new Object[] {} : new Object[] {current(a).teamId()};
    String target =
        "COALESCE(p.deadline,DATE_ADD(COALESCE(p.external_created_at,p.created_at),INTERVAL"
            + " sp.target_hours HOUR))";
    return Map.of(
        "overdue",
        db.queryForList(
            "SELECT p.id,p.title,p.priority,"
                + target
                + " AS deadline FROM pull_requests p JOIN sla_policies sp ON sp.priority=p.priority"
                + " WHERE "
                + target
                + "<CURRENT_TIMESTAMP AND p.status IN ('PENDING_ASSIGNMENT','ASSIGNED','IN_REVIEW')"
                + scope
                + " ORDER BY "
                + target,
            args),
        "upcoming",
        db.queryForList(
            "SELECT p.id,p.title,p.priority,"
                + target
                + " AS deadline FROM pull_requests p JOIN sla_policies sp ON sp.priority=p.priority"
                + " WHERE "
                + target
                + " BETWEEN CURRENT_TIMESTAMP AND DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 4 HOUR) AND"
                + " p.status IN ('PENDING_ASSIGNMENT','ASSIGNED','IN_REVIEW')"
                + scope
                + " ORDER BY "
                + target,
            args));
  }

  @GetMapping("/sla/violations")
  @PreAuthorize("hasAnyRole('ADMIN','TEAM_LEAD')")
  public List<Map<String, Object>> violations(Authentication a) {
    String scope = isAdmin(a) ? "" : " AND p.team_id=?";
    Object[] args = isAdmin(a) ? new Object[] {} : new Object[] {current(a).teamId()};
    return db.queryForList(
        "SELECT e.*,p.title,p.priority FROM sla_events e JOIN pull_requests p ON p.id=e.pr_id WHERE"
            + " 1=1"
            + scope
            + " ORDER BY e.created_at DESC LIMIT 500",
        args);
  }

  @GetMapping("/stale")
  public List<Map<String, Object>> stale(Authentication a) {
    String sql =
        "SELECT DISTINCT"
            + " p.id,p.title,p.status,p.last_activity,TIMESTAMPDIFF(HOUR,p.last_activity,CURRENT_TIMESTAMP)"
            + " AS inactiveHours,CASE WHEN"
            + " TIMESTAMPDIFF(HOUR,p.last_activity,CURRENT_TIMESTAMP)>=72 THEN 'ESCALATION' WHEN"
            + " TIMESTAMPDIFF(HOUR,p.last_activity,CURRENT_TIMESTAMP)>=48 THEN 'CRITICAL' ELSE"
            + " 'WARNING' END AS severity FROM pull_requests p LEFT JOIN review_assignments a ON"
            + " a.pr_id=p.id WHERE p.status IN ('PENDING_ASSIGNMENT','ASSIGNED','IN_REVIEW') AND"
            + " p.last_activity<DATE_SUB(CURRENT_TIMESTAMP,INTERVAL 24 HOUR)";
    if (isAdmin(a)) return db.queryForList(sql + " ORDER BY p.last_activity LIMIT 500");
    if (isLead(a))
      return db.queryForList(
          sql + " AND p.team_id=? ORDER BY p.last_activity LIMIT 500", current(a).teamId());
    return db.queryForList(
        sql + " AND (p.created_by=? OR a.reviewer_id=?) ORDER BY p.last_activity LIMIT 200",
        uid(a),
        uid(a));
  }

  @GetMapping("/notifications")
  public List<Map<String, Object>> notifications(Authentication a) {
    return db.queryForList(
        "SELECT * FROM notifications WHERE user_id=? ORDER BY created_at DESC LIMIT 100", uid(a));
  }

  @GetMapping("/notifications/unread-count")
  public Map<String, Object> unread(Authentication a) {
    return Map.of(
        "count",
        db.queryForObject(
            "SELECT COUNT(*) FROM notifications WHERE user_id=? AND read_at IS NULL",
            Integer.class,
            uid(a)));
  }

  @PatchMapping("/notifications/{id}/read")
  public Map<String, Object> read(@PathVariable long id, Authentication a) {
    db.update(
        "UPDATE notifications SET read_at=CURRENT_TIMESTAMP WHERE id=? AND user_id=?", id, uid(a));
    return Map.of("id", id, "read", true);
  }

  @PatchMapping("/notifications/read-all")
  public Map<String, Object> readAll(Authentication a) {
    int n =
        db.update(
            "UPDATE notifications SET read_at=CURRENT_TIMESTAMP WHERE user_id=? AND read_at IS"
                + " NULL",
            uid(a));
    return Map.of("updated", n);
  }

  @GetMapping("/history")
  public List<Map<String, Object>> history(
      @RequestParam(required = false) Long prId, Authentication a) {
    if (prId != null) {
      requirePrRead(prId, a);
      return db.queryForList(
          "SELECT h.*,u.name AS actor FROM review_history h LEFT JOIN users u ON u.id=h.actor_id"
              + " WHERE h.pr_id=? ORDER BY h.created_at DESC",
          prId);
    }
    String base =
        "SELECT DISTINCT h.*,p.title,u.name AS actor FROM review_history h JOIN pull_requests p ON"
            + " p.id=h.pr_id LEFT JOIN users u ON u.id=h.actor_id LEFT JOIN review_assignments ra"
            + " ON ra.pr_id=p.id WHERE ";
    if (isAdmin(a)) return db.queryForList(base + "1=1 ORDER BY h.created_at DESC LIMIT 500");
    if (isLead(a))
      return db.queryForList(
          base + "p.team_id=? ORDER BY h.created_at DESC LIMIT 500", current(a).teamId());
    return db.queryForList(
        base + "(p.created_by=? OR ra.reviewer_id=?) ORDER BY h.created_at DESC LIMIT 200",
        uid(a),
        uid(a));
  }

  @GetMapping("/analytics/overview")
  @PreAuthorize("hasAnyAuthority('PERM_ANALYTICS_READ_ALL','PERM_ANALYTICS_READ_TEAM')")
  public Map<String, Object> analytics(
      @RequestParam(required = false) Long teamId,
      @RequestParam(required = false) LocalDate from,
      @RequestParam(required = false) LocalDate to,
      Authentication a) {
    TimeWindow window = window(from, to);
    Long scopeTeam = analyticsTeam(teamId, a);
    Timestamp start = Timestamp.valueOf(window.from().atStartOfDay()),
        end = Timestamp.valueOf(window.toExclusive().atStartOfDay());
    String scope = scopeTeam == null ? "" : " AND p.team_id=?";
    var args = new ArrayList<Object>(List.of(start, end));
    if (scopeTeam != null) args.add(scopeTeam);
    var totals =
        one(
            "SELECT COUNT(*) totalPrs,COALESCE(SUM(p.status IN"
                + " ('PENDING_ASSIGNMENT','ASSIGNED')),0)"
                + " pendingReviews,COALESCE(SUM(p.status='IN_REVIEW'),0)"
                + " inProgress,COALESCE(SUM(p.status IN"
                + " ('APPROVED','CHANGES_REQUESTED','REJECTED','CLOSED')),0)"
                + " completed,COALESCE(SUM(COALESCE(p.deadline,DATE_ADD(COALESCE(p.external_created_at,p.created_at),INTERVAL"
                + " sp.target_hours HOUR))<CURRENT_TIMESTAMP AND p.status IN"
                + " ('PENDING_ASSIGNMENT','ASSIGNED','IN_REVIEW')),0) overdue FROM pull_requests p"
                + " JOIN sla_policies sp ON sp.priority=p.priority WHERE"
                + " COALESCE(p.external_created_at,p.created_at)>=? AND"
                + " COALESCE(p.external_created_at,p.created_at)<?"
                + scope,
            args.toArray());
    String scoped =
        " FROM pull_requests p WHERE COALESCE(p.external_created_at,p.created_at)>=? AND"
            + " COALESCE(p.external_created_at,p.created_at)<?"
            + scope;
    var aggregateArgs = args.toArray();
    totals.put("workload", workloadRows(scopeTeam, null));
    totals.put(
        "statusDistribution",
        db.queryForList(
            "SELECT p.status,COUNT(*) AS count" + scoped + " GROUP BY p.status", aggregateArgs));
    totals.put(
        "topReviewers",
        db.queryForList(
            "SELECT u.name,COUNT(*) AS reviews FROM review_assignments a JOIN users u ON"
                + " u.id=a.reviewer_id JOIN pull_requests p ON p.id=a.pr_id WHERE"
                + " a.status='COMPLETED' AND COALESCE(p.external_created_at,p.created_at)>=? AND"
                + " COALESCE(p.external_created_at,p.created_at)<?"
                + scope
                + " GROUP BY u.id ORDER BY reviews DESC LIMIT 5",
            aggregateArgs));
    return totals;
  }

  @GetMapping("/analytics/trends")
  @PreAuthorize("hasAnyAuthority('PERM_ANALYTICS_READ_ALL','PERM_ANALYTICS_READ_TEAM')")
  public List<Map<String, Object>> trends(
      @RequestParam(required = false) LocalDate from,
      @RequestParam(required = false) LocalDate to,
      @RequestParam(required = false) Long teamId,
      Authentication a) {
    TimeWindow w = window(from, to);
    Long scopeTeam = analyticsTeam(teamId, a);
    String sql =
        "SELECT DATE(COALESCE(external_created_at,created_at)) day,COUNT(*) created FROM"
            + " pull_requests WHERE COALESCE(external_created_at,created_at)>=? AND"
            + " COALESCE(external_created_at,created_at)<?";
    var args =
        new ArrayList<Object>(
            List.of(
                Timestamp.valueOf(w.from().atStartOfDay()),
                Timestamp.valueOf(w.toExclusive().atStartOfDay())));
    if (scopeTeam != null) {
      sql += " AND team_id=?";
      args.add(scopeTeam);
    }
    return db.queryForList(
        sql
            + " GROUP BY DATE(COALESCE(external_created_at,created_at)) ORDER BY"
            + " DATE(COALESCE(external_created_at,created_at))",
        args.toArray());
  }

  private Long analyticsTeam(Long requested, Authentication a) {
    if (isAdmin(a)) return requested;
    Long own = current(a).teamId();
    if (requested != null && !Objects.equals(requested, own)) forbidden();
    return own;
  }

  private TimeWindow window(LocalDate from, LocalDate to) {
    LocalDate end = to == null ? LocalDate.now(java.time.ZoneOffset.UTC) : to;
    LocalDate start = from == null ? end.minusDays(29) : from;
    if (start.isAfter(end) || java.time.temporal.ChronoUnit.DAYS.between(start, end) > 365)
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Date range must be valid and at most 366 days");
    return new TimeWindow(start, end.plusDays(1));
  }

  private List<Map<String, Object>> recommendations(long prId) {
    var p = one("SELECT team_id AS teamId,complexity FROM pull_requests WHERE id=?", prId);
    var required =
        db
            .queryForList(
                "SELECT s.name FROM pr_skills ps JOIN skills s ON s.id=ps.skill_id WHERE"
                    + " ps.pr_id=?",
                prId)
            .stream()
            .map(x -> x.get("name").toString())
            .toList();
    var candidates =
        db.queryForList(
            "SELECT u.id,u.name,u.expertise,u.max_reviews AS"
                + " capacity,u.available,COALESCE(u.team_id,0) teamId,u.avg_review_hours AS"
                + " avgHours,(SELECT COUNT(*) FROM review_assignments a WHERE a.reviewer_id=u.id"
                + " AND a.status IN ('ASSIGNED','ACCEPTED','IN_REVIEW')) AS reviewer_load,(SELECT"
                + " COUNT(*) FROM review_assignments a WHERE a.reviewer_id=u.id AND"
                + " a.status='COMPLETED') AS completed,(SELECT COUNT(*) FROM developer_skills ds"
                + " JOIN skills s ON s.id=ds.skill_id WHERE ds.user_id=u.id AND s.name IN (SELECT"
                + " sk.name FROM pr_skills ps JOIN skills sk ON sk.id=ps.skill_id WHERE"
                + " ps.pr_id=?)) AS matched FROM users u WHERE u.role='DEVELOPER' AND u.active=1"
                + " AND u.available=1 AND (u.team_id=? OR ? IS NULL)",
            prId,
            p.get("teamId"),
            p.get("teamId"));
    var out = new ArrayList<Map<String, Object>>();
    for (var c : candidates) {
      int load = ((Number) c.get("reviewer_load")).intValue(),
          cap = ((Number) c.get("capacity")).intValue(),
          match =
              required.isEmpty()
                  ? 50
                  : (int)
                      Math.round(100.0 * ((Number) c.get("matched")).intValue() / required.size());
      if (load >= cap) continue;
      double expertise = Math.min(100, ((Number) c.get("expertise")).intValue() * 20.0);
      double workload = 100.0 * (cap - load) / cap;
      double perf =
          ((Number) c.get("completed")).intValue() > 0
              ? Math.min(100, 70 + ((Number) c.get("completed")).intValue())
              : 70;
      int score = ReviewerScoringService.score(match, (int) workload, (int) expertise, (int) perf);
      out.add(
          Map.of(
              "developerId",
              c.get("id"),
              "name",
              c.get("name"),
              "score",
              score,
              "skillMatch",
              match,
              "currentWorkload",
              load,
              "capacity",
              cap,
              "capacityRemaining",
              cap - load,
              "expertiseMatch",
              (int) expertise,
              "reason",
              match >= 80
                  ? "Strong skill match with capacity available"
                  : "Available reviewer with complementary expertise"));
    }
    out.sort(Comparator.comparingInt(x -> -((Number) x.get("score")).intValue()));
    return out;
  }

  private Map<String, Object> assignmentStatus(long id, long actor, String status) {
    var row =
        one("SELECT reviewer_id,pr_id,status FROM review_assignments WHERE id=? FOR UPDATE", id);
    if (((Number) row.get("reviewer_id")).longValue() != actor)
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    if (!"ASSIGNED".equals(row.get("status")))
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Assignment is not awaiting response");
    long pr = ((Number) row.get("pr_id")).longValue();
    db.update("UPDATE review_assignments SET status=? WHERE id=?", status, id);
    if (status.equals("DECLINED")) {
      Integer remaining =
          db.queryForObject(
              "SELECT COUNT(*) FROM review_assignments WHERE pr_id=? AND status IN"
                  + " ('ASSIGNED','ACCEPTED','IN_REVIEW')",
              Integer.class,
              pr);
      if (remaining == 0)
        db.update(
            "UPDATE pull_requests SET status='PENDING_ASSIGNMENT',last_activity=CURRENT_TIMESTAMP"
                + " WHERE id=? AND status='ASSIGNED'",
            pr);
    }
    event(pr, actor, "ASSIGNMENT_" + status, "Assignment " + status.toLowerCase());
    return Map.of("id", id, "status", status);
  }

  private Map<String, Object> assignmentAction(
      long id, long actor, String from, String to, String timestamp) {
    var row = one("SELECT reviewer_id,pr_id,status FROM review_assignments WHERE id=?", id);
    if (((Number) row.get("reviewer_id")).longValue() != actor)
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    if (!from.equals(row.get("status")))
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid assignment transition");
    db.update(
        "UPDATE review_assignments SET status=?," + timestamp + "=CURRENT_TIMESTAMP WHERE id=?",
        to,
        id);
    if (to.equals("IN_REVIEW"))
      db.update(
          "UPDATE pull_requests SET status='IN_REVIEW',last_activity=CURRENT_TIMESTAMP WHERE id=?",
          row.get("pr_id"));
    else
      db.update(
          "UPDATE pull_requests SET last_activity=CURRENT_TIMESTAMP WHERE id=?", row.get("pr_id"));
    event(
        ((Number) row.get("pr_id")).longValue(),
        actor,
        "REVIEW_" + to,
        "Review " + to.toLowerCase());
    return Map.of("id", id, "status", to);
  }

  private void transition(long prId, long actor, Set<String> from, String to) {
    var p = one("SELECT status FROM pull_requests WHERE id=? FOR UPDATE", prId);
    if (!from.contains(p.get("status")))
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid PR lifecycle transition");
    db.update(
        "UPDATE pull_requests SET status=?,last_activity=CURRENT_TIMESTAMP WHERE id=?", to, prId);
    event(prId, actor, "PR_" + to, "Pull request " + to.toLowerCase());
  }

  private void invalidateWorkloadAfterCommit() {
    if (org.springframework.transaction.support.TransactionSynchronizationManager
        .isActualTransactionActive()) {
      org.springframework.transaction.support.TransactionSynchronizationManager
          .registerSynchronization(
              new org.springframework.transaction.support.TransactionSynchronization() {
                @Override
                public void afterCommit() {
                  workloadCache.invalidateAll();
                }
              });
    } else workloadCache.invalidateAll();
  }

  private void event(long pr, long actor, String kind, String description) {
    invalidateWorkloadAfterCommit();
    db.update("UPDATE pull_requests SET last_activity=CURRENT_TIMESTAMP WHERE id=?", pr);
    db.update(
        "INSERT INTO review_history(pr_id,actor_id,event_type,description) VALUES(?,?,?,?)",
        pr,
        actor,
        kind,
        description);
    db.update(
        "INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,detail)"
            + " VALUES(?,?,'PULL_REQUEST',?,?)",
        actor,
        kind,
        pr,
        description);
  }

  private Map<String, Object> one(String q, Object... args) {
    var rows = db.queryForList(q, args);
    if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
    return new LinkedHashMap<>(rows.get(0));
  }

  private long uid(Authentication a) {
    try {
      return Long.parseLong(a.getName());
    } catch (Exception ex) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
  }

  private boolean isAdmin(Authentication a) {
    return a != null
        && a.getAuthorities().stream().anyMatch(x -> x.getAuthority().equals("ROLE_ADMIN"));
  }

  private boolean isLead(Authentication a) {
    return a != null
        && a.getAuthorities().stream().anyMatch(x -> x.getAuthority().equals("ROLE_TEAM_LEAD"));
  }

  @PostMapping("/pull-requests/{id}/comments")
  @PreAuthorize("hasAnyAuthority('PERM_COMMENT_CREATE','PERM_PR_MANAGE_TEAM','PERM_PR_READ_ALL')")
  @Transactional
  public Map<String, Object> addComment(
      @PathVariable long id, @Valid @RequestBody Comment body, Authentication a) {
    requirePrRead(id, a);
    long actor = uid(a);
    if (!isAdmin(a) && !isLead(a)) {
      Integer n =
          db.queryForObject(
              "SELECT COUNT(*) FROM review_assignments WHERE pr_id=? AND reviewer_id=? AND status"
                  + " IN ('ACCEPTED','IN_REVIEW','COMPLETED')",
              Integer.class,
              id,
              actor);
      if (n == null || n == 0) forbidden();
    }
    db.update(
        "INSERT INTO review_comments(pr_id,author_id,body) VALUES(?,?,?)",
        id,
        actor,
        body.body().trim());
    Long commentId = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    event(id, actor, "COMMENT_ADDED", "Added a review comment");
    return one(
        "SELECT c.id,c.pr_id AS prId,c.body,c.created_at AS createdAt,u.name AS author FROM"
            + " review_comments c JOIN users u ON u.id=c.author_id WHERE c.id=?",
        commentId);
  }

  private Map<String, Object> prDetail(long id) {
    var p =
        one(
            "SELECT p.*,COALESCE(p.external_author,u.name) AS creator FROM pull_requests p JOIN"
                + " users u ON u.id=p.created_by WHERE p.id=?",
            id);
    p.put(
        "skills",
        db.queryForList(
            "SELECT s.name,ps.skill_id AS id FROM pr_skills ps JOIN skills s ON s.id=ps.skill_id"
                + " WHERE ps.pr_id=?",
            id));
    p.put(
        "assignments",
        db.queryForList(
            "SELECT a.*,u.name AS reviewer FROM review_assignments a JOIN users u ON"
                + " u.id=a.reviewer_id WHERE a.pr_id=?",
            id));
    p.put(
        "comments",
        db.queryForList(
            "SELECT c.id,c.body,c.created_at,u.name AS author FROM review_comments c JOIN users u"
                + " ON u.id=c.author_id WHERE c.pr_id=? ORDER BY c.created_at",
            id));
    p.put(
        "history",
        db.queryForList(
            "SELECT h.*,u.name AS actor FROM review_history h LEFT JOIN users u ON u.id=h.actor_id"
                + " WHERE h.pr_id=? ORDER BY h.created_at",
            id));
    return p;
  }

  private AuthService.AuthenticatedUser current(Authentication a) {
    return auth.loadUser(uid(a));
  }

  private void requireTeam(Long team, Authentication a) {
    if (isAdmin(a)) return;
    if (team == null || !Objects.equals(team, current(a).teamId())) forbidden();
  }

  private void requirePrRead(long id, Authentication a) {
    var p = one("SELECT team_id,created_by FROM pull_requests WHERE id=?", id);
    if (isAdmin(a)) return;
    if (isLead(a)) {
      requireTeam(number(p.get("team_id")), a);
      return;
    }
    Integer n =
        db.queryForObject(
            "SELECT COUNT(*) FROM review_assignments WHERE pr_id=? AND reviewer_id=?",
            Integer.class,
            id,
            uid(a));
    if (((Number) p.get("created_by")).longValue() != uid(a) && (n == null || n == 0)) forbidden();
  }

  private void requirePrManage(long id, Authentication a) {
    var p = one("SELECT team_id,created_by FROM pull_requests WHERE id=?", id);
    if (isAdmin(a)) return;
    if (isLead(a)) {
      requireTeam(number(p.get("team_id")), a);
      return;
    }
    if (((Number) p.get("created_by")).longValue() != uid(a)) forbidden();
  }

  private List<Map<String, Object>> workloadRows(Long teamId, Long userId) {
    if (userId == null) {
      var cached = workloadCache.get(teamId);
      if (cached != null) return cached;
    }
    String q =
        "SELECT u.id,u.name,u.team_id AS teamId,u.max_reviews AS capacity,u.available,COUNT(a.id)"
            + " AS activeReviews,ROUND(COUNT(a.id)*100.0/u.max_reviews) AS workloadPercent,CASE"
            + " WHEN COUNT(a.id)*100.0/u.max_reviews<=50 THEN 'GREEN' WHEN"
            + " COUNT(a.id)*100.0/u.max_reviews<=80 THEN 'YELLOW' ELSE 'RED' END AS level FROM"
            + " users u LEFT JOIN review_assignments a ON a.reviewer_id=u.id AND a.status IN"
            + " ('ASSIGNED','ACCEPTED','IN_REVIEW') WHERE u.role='DEVELOPER' AND u.active=1";
    if (teamId != null) q += " AND u.team_id=" + teamId;
    if (userId != null) q += " AND u.id=" + userId;
    var rows = db.queryForList(q + " GROUP BY u.id ORDER BY workloadPercent DESC");
    if (userId == null) workloadCache.put(teamId, rows);
    return rows;
  }

  private Long number(Object value) {
    return value == null ? null : ((Number) value).longValue();
  }

  private record TimeWindow(LocalDate from, LocalDate toExclusive) {}

  private void forbidden() {
    throw new ResponseStatusException(
        HttpStatus.FORBIDDEN, "You do not have access to this resource");
  }

  public record Team(@NotBlank @Size(max = 120) String name) {}

  public record NewUser(
      @NotBlank @Size(max = 140) String name,
      @NotBlank @Email @Size(max = 190) String email,
      @NotBlank @Size(min = 12, max = 100) String password,
      @NotNull @Pattern(regexp = "ADMIN|TEAM_LEAD|DEVELOPER") String role,
      Long teamId,
      @Min(1) @Max(5) int expertise,
      @Min(1) @Max(50) int maxReviews) {}

  public record Availability(boolean available) {}

  public record Active(boolean active) {}

  public record UserUpdate(
      @NotBlank @Size(max = 140) String name,
      @NotBlank @Email @Size(max = 190) String email,
      @NotNull @Pattern(regexp = "ADMIN|TEAM_LEAD|DEVELOPER") String role,
      Long teamId,
      @Min(1) @Max(5) int expertise,
      @Min(1) @Max(50) int maxReviews) {}

  public record Skill(@NotBlank @Size(max = 80) String name, @Min(1) @Max(5) int level) {}

  public record SkillUpdate(@NotNull @Size(max = 50) List<@Valid Skill> skills) {}

  public record NewPr(
      @NotBlank @Size(max = 240) String title,
      @Size(max = 10000) String description,
      @NotBlank @Size(max = 180) String repository,
      @NotBlank @Size(max = 180) String sourceBranch,
      @NotBlank @Size(max = 180) String targetBranch,
      @NotNull @Size(max = 20) List<@NotBlank @Size(max = 80) String> skills,
      @NotNull @Pattern(regexp = "CRITICAL|HIGH|MEDIUM|LOW") String priority,
      @Min(1) @Max(5) int complexity,
      @jakarta.validation.constraints.Future Instant deadline) {}

  public record Assign(@Positive long prId, @Positive long reviewerId) {}

  public record Simulation(@NotNull @Size(min = 1, max = 100) List<@Positive Long> prIds) {}

  public record Decision(@Pattern(regexp = "APPROVED|CHANGES_REQUESTED|REJECTED") String status) {}

  public record Comment(@NotBlank @Size(max = 10000) String body) {}

  public record SlaPolicy(@Min(1) @Max(720) int targetHours) {}
}
