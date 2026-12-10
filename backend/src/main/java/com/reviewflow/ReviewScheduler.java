package com.reviewflow;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@EnableScheduling
public class ReviewScheduler {
  private final JdbcTemplate db;

  public ReviewScheduler(JdbcTemplate db) {
    this.db = db;
  }

  @Scheduled(fixedDelayString = "${reviewflow.sla-check-ms:300000}")
  @Transactional
  public void checkSla() {
    List<Map<String, Object>> requests =
        db.queryForList(
            """
SELECT p.id,p.created_by,p.title,p.deadline,COALESCE(p.external_created_at,p.created_at) AS created_at,sp.target_hours
FROM pull_requests p JOIN sla_policies sp ON sp.priority=p.priority
WHERE p.status IN ('PENDING_ASSIGNMENT','ASSIGNED','IN_REVIEW')
AND (p.deadline IS NOT NULL OR DATE_ADD(COALESCE(p.external_created_at,p.created_at),INTERVAL sp.target_hours HOUR) <= DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 2 HOUR))
""");
    for (var pr : requests) {
      long id = ((Number) pr.get("id")).longValue();
      var deadline = pr.get("deadline");
      if (deadline != null) {
        int near =
            db.update(
                "INSERT IGNORE INTO sla_events(pr_id,event_type) SELECT ?,'AT_RISK' WHERE ? <="
                    + " DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 2 HOUR) AND ? > CURRENT_TIMESTAMP",
                id,
                deadline,
                deadline);
        if (near > 0)
          notifyReviewers(
              id,
              ((Number) pr.get("created_by")).longValue(),
              "SLA_AT_RISK",
              "Review deadline is within two hours: " + pr.get("title"));
        int late =
            db.update(
                "INSERT IGNORE INTO sla_events(pr_id,event_type) SELECT ?,'OVERDUE' WHERE ? <"
                    + " CURRENT_TIMESTAMP",
                id,
                deadline);
        if (late > 0) {
          auditEvent(
              id,
              ((Number) pr.get("created_by")).longValue(),
              "SLA_VIOLATION",
              "Review deadline passed");
          notifyReviewers(
              id,
              ((Number) pr.get("created_by")).longValue(),
              "SLA_OVERDUE",
              "Review is overdue: " + pr.get("title"));
        }
      }
      if (deadline == null) {
        int policyNear =
            db.update(
                "INSERT IGNORE INTO sla_events(pr_id,event_type) SELECT ?,'TARGET_AT_RISK' WHERE"
                    + " DATE_ADD(?,INTERVAL ? HOUR)>CURRENT_TIMESTAMP AND DATE_ADD(?,INTERVAL ?"
                    + " HOUR)<=DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 2 HOUR)",
                id,
                pr.get("created_at"),
                pr.get("target_hours"),
                pr.get("created_at"),
                pr.get("target_hours"));
        if (policyNear > 0)
          notifyReviewers(
              id,
              ((Number) pr.get("created_by")).longValue(),
              "SLA_TARGET_AT_RISK",
              "Configured priority target is within two hours: " + pr.get("title"));
      }
      int targetMiss =
          db.update(
              "INSERT IGNORE INTO sla_events(pr_id,event_type) SELECT ?,'TARGET_MISSED' WHERE ? IS"
                  + " NULL AND ? < DATE_SUB(CURRENT_TIMESTAMP,INTERVAL ? HOUR)",
              id,
              deadline,
              pr.get("created_at"),
              pr.get("target_hours"));
      if (targetMiss > 0) {
        auditEvent(
            id,
            ((Number) pr.get("created_by")).longValue(),
            "SLA_TARGET_MISSED",
            "Configured priority target was exceeded");
        notifyReviewers(
            id,
            ((Number) pr.get("created_by")).longValue(),
            "SLA_TARGET_MISSED",
            "Configured review target was exceeded: " + pr.get("title"));
      }
      for (String level : List.of("24H", "48H", "72H")) {
        int hours = Integer.parseInt(level.substring(0, level.length() - 1));
        int inactive =
            db.update(
                "INSERT IGNORE INTO stale_events(pr_id,event_type) SELECT ?,? FROM pull_requests"
                    + " WHERE id=? AND last_activity<=DATE_SUB(CURRENT_TIMESTAMP,INTERVAL ? HOUR)",
                id,
                level,
                id,
                hours);
        if (inactive > 0) {
          auditEvent(
              id,
              ((Number) pr.get("created_by")).longValue(),
              "STALE_" + level,
              "Review inactive for " + level);
          notifyReviewers(
              id,
              ((Number) pr.get("created_by")).longValue(),
              "STALE_" + level,
              "Review has been inactive for " + level + ": " + pr.get("title"));
        }
      }
    }
  }

  private void notifyReviewers(long pr, long creator, String kind, String message) {
    db.update(
        "INSERT INTO notifications(user_id,pr_id,kind,message) SELECT ?,?, ?,? WHERE NOT EXISTS"
            + " (SELECT 1 FROM notifications WHERE pr_id=? AND kind=? AND"
            + " created_at>DATE_SUB(CURRENT_TIMESTAMP,INTERVAL 1 DAY))",
        creator,
        pr,
        kind,
        message,
        pr,
        kind);
    db.update(
        "INSERT INTO notifications(user_id,pr_id,kind,message) SELECT reviewer_id,?,?,? FROM"
            + " review_assignments WHERE pr_id=? AND status IN ('ASSIGNED','ACCEPTED','IN_REVIEW')"
            + " AND reviewer_id<>?",
        pr,
        kind,
        message,
        pr,
        creator);
  }

  private void auditEvent(long pr, long actor, String kind, String description) {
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
}
