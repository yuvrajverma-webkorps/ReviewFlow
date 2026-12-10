# Architecture

```mermaid
flowchart TB
 UI[React UI] -->|HttpOnly session cookies + XSRF| API[Spring Boot API]
 API --> SEC[Spring Security + JWT + DB permissions]
 API --> SQL[Transactional JDBC services]
 SQL --> DB[(MySQL / Flyway)]
 API --> WC[Workload cache service]
 API -->|HTTPS bearer token, read-only polling| GH[GitHub REST API]
 WC -->|20 second TTL; fail open| R[(Redis)]
 SCH[Scheduled SLA and stale scan] --> DB
 SCH --> N[Notifications + audit/history]
```

`ReviewFlowApi` maps HTTP routes and checks resource scope; `AuthService` manages login, hashed refresh sessions, password reset and token revocation. `TokenService` issues short-lived HS256 tokens from a required Base64 secret. `LoginRateLimiter` applies a Redis-backed per-IP sign-in window and leaves the per-account lockout active if Redis is down. `JwtAuthenticationFilter` validates revocation against the database, reloads the active user and current role permissions, then builds Spring authorities. Cookie-authenticated writes require CSRF. The browser stores its profile in memory and never stores tokens in local storage.

Flyway owns schema changes, with JPA schema generation disabled. V1 defines the review domain and seed data; V2 adds permission roles and identity/session/audit tables; V3 adds idempotent stale escalation history; V4 adds GitHub connection, repository, and PR source metadata. GitHub credentials are encrypted using AES-GCM and are used by a scheduled five-minute read-only poller. Each repository poll fetches at most 2,000 most recently updated pull requests. Workload values are cached per team for 20 seconds; Redis errors fall back to MySQL. Assignment/lifecycle events invalidate cached workload keys.

Assignment capacity checks serialize on row locks and recheck reviewer eligibility, team, duplicate assignment and capacity inside the write transaction. Simulation reuses recommendation ranking and projected counts without database writes. The scheduler creates unique SLA/staleness events and emits associated history, audit and reviewer/creator notifications.

## Review state

```mermaid
stateDiagram-v2
 [*] --> PENDING_ASSIGNMENT: create
 PENDING_ASSIGNMENT --> ASSIGNED: assign
 ASSIGNED --> PENDING_ASSIGNMENT: all reviewers decline
 ASSIGNED --> IN_REVIEW: reviewer starts
 IN_REVIEW --> APPROVED: decision
 IN_REVIEW --> CHANGES_REQUESTED: decision
 IN_REVIEW --> REJECTED: decision
 PENDING_ASSIGNMENT --> CANCELLED: cancel
 ASSIGNED --> CANCELLED: cancel
```

## Operational limits

Email delivery, external rate limiting, OpenAPI, full database-backed integration/concurrency tests and deployment review are not included. The local Compose stack and MySQL-specific migrations still require verification in a Docker-enabled environment.
