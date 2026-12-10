# Database design

Flyway applies four ordered migrations: V1 creates the review domain and seed policies; V2 adds the role/permission matrix, account lock fields, refresh/password-reset/access-token sessions and login audit; V3 adds de-duplicated 24/48/72-hour stale escalation events; V4 adds GitHub connections/repositories and external PR metadata.

The `scm_connections` table stores team-scoped GitHub account metadata and an encrypted personal access token. `scm_repositories` stores discovered repositories and selection/sync state. Imported pull requests retain their source repository, upstream ID/URL/author/state, timestamps, draft flag and change statistics in `pull_requests`; a unique `(source_repo_id, external_id)` key makes repeated syncs idempotent. Disconnecting clears the encrypted credential and selection while preserving imported review history.

Together the migrations create these tables:

| Table                                | Purpose                                                            |
| ------------------------------------ | ------------------------------------------------------------------ |
| teams                                | Engineering groups                                                 |
| users                                | Account, role, capacity, expertise, availability                   |
| skills                               | Technology vocabulary                                              |
| developer_skills                     | Developer skill and level join                                     |
| pull_requests                        | Review request, owner, team, status, SLA deadline                  |
| pr_skills                            | Required technology join                                           |
| review_assignments                   | Reviewer workflow state and timestamps                             |
| review_comments                      | Review discussion schema                                           |
| review_history                       | Append-only application event trail                                |
| notifications                        | In-app user messages and read timestamp                            |
| sla_policies                         | Priority-to-target-hour rules                                      |
| sla_events                           | De-duplicated SLA event per PR and kind                            |
| audit_logs                           | Actor/action/entity record                                         |
| roles, permissions, role_permissions | Database-backed authorization matrix                               |
| refresh_tokens, access_tokens        | Hashed refresh sessions and revocable short-lived access-token IDs |
| password_reset_tokens                | Hashed one-time password reset tokens                              |
| login_audit_events                   | Login outcome and source audit trail                               |
| stale_events                         | De-duplicated stale escalation per PR and inactivity threshold     |
| scm_connections                      | Team-owned GitHub identity, encrypted credential and sync health   |
| scm_repositories                     | Discovered repository catalog, selection and sync health           |

Foreign keys enforce relationships. Indexes target PR status/deadline, assignment reviewer/status and history PR/time. MySQL stores timestamps. Hibernate does not create the schema; Flyway applies migrations and JPA/JDBC operate against the declared tables.

The initial runner adds three teams, admin and lead accounts, twelve developers, their skill links, sample requests in multiple states and sample history/notifications. Passwords are BCrypt hashes.
