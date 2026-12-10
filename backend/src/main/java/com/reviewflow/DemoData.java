package com.reviewflow;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
public class DemoData {
  @Bean
  ApplicationRunner seedReviewFlow(JdbcTemplate db, PasswordEncoder encoder) {
    return args -> {
      if (db.queryForObject("SELECT COUNT(*) FROM users", Integer.class) > 0) return;
      String hash = encoder.encode("ReviewFlow!2026");
      db.update(
          "INSERT INTO users(name,email,password_hash,role,team_id,expertise,max_reviews)"
              + " VALUES('Alex Morgan','admin@reviewflow.local',?,'ADMIN',1,5,8)",
          hash);
      db.update(
          "INSERT INTO users(name,email,password_hash,role,team_id,expertise,max_reviews)"
              + " VALUES('Jordan Lee','lead@reviewflow.local',?,'TEAM_LEAD',1,4,7)",
          hash);
      String[][] dev = {
        {"Sam Rivera", "Platform", "4", "5"},
        {"Taylor Kim", "Platform", "5", "4"},
        {"Morgan Chen", "Platform", "3", "6"},
        {"Avery Patel", "Platform", "4", "3"},
        {"Casey Brooks", "Product", "4", "5"},
        {"Riley Shah", "Product", "3", "4"},
        {"Jamie Park", "Product", "5", "6"},
        {"Drew Wilson", "Product", "2", "5"},
        {"Quinn Davis", "Data", "5", "4"},
        {"Skyler Reed", "Data", "4", "6"},
        {"Robin Ali", "Data", "3", "3"},
        {"Cameron Fox", "Data", "4", "5"}
      };
      String[] skills = {
        "Java,Spring Boot,Docker",
        "Java,MySQL,AWS",
        "React,JavaScript,Docker",
        "Spring Boot,PostgreSQL,Kubernetes",
        "React,Angular,MySQL",
        "Python,AWS,Docker",
        "Python,PostgreSQL,Kubernetes",
        "React,Java,MySQL",
        "Python,AWS,PostgreSQL",
        "Java,Spring Boot,Kubernetes",
        "Docker,AWS,MySQL",
        "React,Python,Spring Boot"
      };
      for (int i = 0; i < dev.length; i++) {
        String[] d = dev[i];
        long team = db.queryForObject("SELECT id FROM teams WHERE name=?", Long.class, d[1]);
        db.update(
            "INSERT INTO"
                + " users(name,email,password_hash,role,team_id,expertise,max_reviews,avg_review_hours)"
                + " VALUES(?,?,?,'DEVELOPER',?,?,?,?)",
            d[0],
            d[0].toLowerCase().replace(' ', '.') + "@reviewflow.local",
            hash,
            team,
            Integer.parseInt(d[2]),
            Integer.parseInt(d[3]),
            18 + i * 2);
        long uid =
            db.queryForObject(
                "SELECT id FROM users WHERE email=?",
                Long.class,
                d[0].toLowerCase().replace(' ', '.') + "@reviewflow.local");
        for (String skill : skills[i].split(",")) {
          db.update(
              "INSERT INTO skills(name) VALUES(?) ON DUPLICATE KEY UPDATE name=VALUES(name)",
              skill);
          db.update(
              "INSERT IGNORE INTO developer_skills(user_id,skill_id,level) SELECT ?,id,? FROM"
                  + " skills WHERE name=?",
              uid,
              3 + i % 3,
              skill);
        }
      }
      String[][] prs = {
        {
          "Add token refresh support",
          "reviewflow/api",
          "feature/token-refresh",
          "main",
          "HIGH",
          "3",
          "1"
        },
        {
          "Improve dashboard load time",
          "reviewflow/web",
          "perf/dashboard",
          "main",
          "MEDIUM",
          "2",
          "5"
        },
        {"Document data import", "reviewflow/etl", "docs/import", "main", "LOW", "1", "9"},
        {
          "Fix session validation",
          "reviewflow/api",
          "fix/session-check",
          "main",
          "CRITICAL",
          "4",
          "2"
        },
        {"Add team filters", "reviewflow/web", "feature/team-filter", "main", "MEDIUM", "2", "6"},
        {
          "Normalize event timestamps",
          "reviewflow/etl",
          "fix/utc-events",
          "main",
          "HIGH",
          "3",
          "11"
        }
      };
      for (int i = 0; i < prs.length; i++) {
        String[] p = prs[i];
        long creator = i % 2 == 0 ? 2 : 3;
        long team = db.queryForObject("SELECT team_id FROM users WHERE id=?", Long.class, creator);
        String status = i == 1 ? "IN_REVIEW" : i == 2 ? "APPROVED" : "PENDING_ASSIGNMENT";
        db.update(
            "INSERT INTO"
                + " pull_requests(title,description,repository,source_branch,target_branch,created_by,team_id,status,priority,complexity,deadline,last_activity)"
                + " VALUES(?,?,?,?,'main',?,?,?,?,?,DATE_ADD(CURRENT_TIMESTAMP,INTERVAL ?"
                + " HOUR),DATE_SUB(CURRENT_TIMESTAMP,INTERVAL ? HOUR))",
            p[0],
            "Demonstration pull request for " + p[0],
            p[1],
            p[2],
            creator,
            team,
            status,
            p[4],
            Integer.parseInt(p[5]),
            Integer.parseInt(p[6]),
            i == 0 ? 2 : 4);
        long pr = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        String required =
            i % 3 == 0 ? "Java,Spring Boot" : i % 3 == 1 ? "React,MySQL" : "Python,Docker";
        for (String s : required.split(","))
          db.update(
              "INSERT INTO pr_skills(pr_id,skill_id) SELECT ?,id FROM skills WHERE name=?", pr, s);
        db.update(
            "INSERT INTO review_history(pr_id,actor_id,event_type,description)"
                + " VALUES(?,?,'PR_CREATED','Seeded sample review request')",
            pr,
            creator);
        if (status.equals("IN_REVIEW")) {
          db.update(
              "INSERT INTO review_assignments(pr_id,reviewer_id,status,started_at)"
                  + " VALUES(?,6,'IN_REVIEW',CURRENT_TIMESTAMP)",
              pr);
        }
        if (status.equals("APPROVED")) {
          db.update(
              "INSERT INTO review_history(pr_id,actor_id,event_type,description)"
                  + " VALUES(?,?,'PR_APPROVED','Historical review approved')",
              pr,
              creator);
        }
      }
      db.update(
          "INSERT INTO notifications(user_id,kind,message) VALUES(3,'WELCOME','Welcome to"
              + " ReviewFlow. Your review queue is ready.'),(4,'WELCOME','Welcome to ReviewFlow."
              + " Your review queue is ready.')");
    };
  }
}
