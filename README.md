# ReviewFlow – Smart Code Review Management System

ReviewFlow is a runnable full-stack code review workflow application for engineering teams. The current build includes reviewer recommendations, transactional capacity checks, assignment simulation, team-scoped visibility, operational monitoring and a React dashboard.

## Stack

- Java 21 target, Spring Boot 3.4, Spring Security, JDBC, Bean Validation and Actuator
- React 18, TypeScript, Vite, React Router, TanStack Query, Axios and Recharts
- MySQL 8 with Flyway migrations; Hibernate schema generation is disabled
- Redis-backed 20-second team workload cache with database fallback
- Docker Compose for MySQL, Redis, API and Nginx-served frontend

## Start locally

Start Docker Desktop, open PowerShell in this folder, and run:

```powershell
docker compose up --build -d
```

This Compose project keeps the existing `project1` stack name so it updates the existing ReviewFlow containers and database volume instead of starting a second stack that competes for ports 3010/6380/8085/8086.

Open <http://localhost:8085>. The API health endpoint is <http://localhost:8086/actuator/health>. Stop the application with `docker compose down`.

The Compose build compiles the Java 21 backend and React frontend inside Linux containers and starts MySQL and Redis. It does not require Python, Maven, Node.js, or npm on the Windows host. ReviewFlow uses ports immediately after AssetSphere: web 8085, API 8086, MySQL 3010, and Redis 6380. All host ports bind to `127.0.0.1`. If any of these are occupied, set `REVIEWFLOW_WEB_PORT`, `REVIEWFLOW_API_PORT`, `REVIEWFLOW_MYSQL_PORT`, or `REVIEWFLOW_REDIS_PORT` in `.env` to another free port.

Docker Desktop must be running and your Windows account must have access to its engine. A `permission denied` error for the Docker named pipe means Windows has not granted that access; an administrator must decide whether to add the account to the `docker-users` group. Docker access can run privileged containers and mount host files, so the project does not attempt to change that Windows permission.

MySQL readiness uses `mysqladmin ping` with a 30-second first-start grace period. If MySQL is still unhealthy after that, inspect its output with `docker compose logs --tail=150 mysql`; keep the volume unless you intentionally want to erase the local database.

### IntelliJ IDEA

Open this folder as the IntelliJ project and reload `backend/pom.xml` as a Maven project if IntelliJ has not imported it yet. The project language level is Java 21; the installed JDK 25 remains selected as the IDE SDK, while Docker builds and runs the backend on Java 21. Select **ReviewFlow - Docker Compose** to build/start the full stack, or select **ReviewFlow - Spring Boot** to launch `com.reviewflow.ReviewFlowApplication` directly in the IDE. The Spring Boot profile loads the ignored root `.env` as Spring properties, so local database settings and the JWT secret are not copied into the shared run configuration. For the Spring Boot profile, start MySQL and Redis with `docker compose up -d mysql redis`; if the Compose backend is already running on port 8086, stop just that service with `docker compose stop backend` before launching the IDE profile. You can keep the Compose frontend running at `http://localhost:8085`. IntelliJ's Docker integration must be connected to Docker Desktop for Compose profiles. Stop the full stack with `docker compose down` when finished.

## Demo accounts

All seeded accounts use `ReviewFlow!2026`:

- Admin: `admin@reviewflow.local`
- Team lead: `lead@reviewflow.local`
- Developers: `sam.rivera@reviewflow.local`, `taylor.kim@reviewflow.local`, and ten others

Use these credentials for local evaluation only. Replace or remove them before any shared deployment. The seed inserts demo accounts only when the users table is empty.

## Authentication and authorization

The authentication design follows the defensive patterns inspected in the user's AssetSphere example, adapted to ReviewFlow:

- BCrypt password hashing, timing-safe unknown-user checks, failed-login auditing, a five-failure/15-minute account lock and a Redis IP limit of 30 sign-in attempts per 15 minutes (fail-open if Redis is unavailable)
- 15-minute signed HS256 access JWTs in HttpOnly, SameSite=Strict cookies; refresh tokens are opaque random values stored only as SHA-256 hashes and rotated on use
- Refresh token families and access-token IDs are persisted so logout, password change/reset, account deactivation and refresh-token replay revoke active sessions
- A database-backed role/permission matrix is loaded for each authenticated request, so permission changes take effect without waiting for a token refresh
- CSRF cookies/headers protect cookie-authenticated writes. Explicit Bearer-token clients can opt into the documented CSRF exception.
- Protected queries and mutations enforce team, creator, assignment and administrator scope where applicable; unauthorized responses use problem JSON

Password reset tokens are hashed and expire after 30 minutes. The application currently has no email delivery integration; reset-token exposure is disabled by default and can only be enabled explicitly for local development. Configure secure cookies, TLS, managed secrets, email delivery, and edge-level rate limits before deployment; the app-level Redis limit is a second layer and fails open during Redis outages.

## Reviewer scoring and simulation

Recommendations consider skill overlap (40%), remaining capacity (25%), expertise (20%) and a historical performance signal (15%). A recommendation includes factor values and a short reason. Ineligible, unavailable, inactive and over-capacity developers are excluded. Assignment locks the PR/reviewer rows and rechecks team, role, capacity and duplicate assignment in a transaction. Simulation uses projected in-memory counts and never writes assignments.

## Main application areas

- Pull requests: create, view, assign, comment, cancel and record a reviewer decision, with role-scoped status/team/date filters and bounded pagination
- Reviewers: availability and skill profile; admins can create, edit and deactivate accounts and create/rename teams
- Workload: reviewer capacity state, team cache and assignment simulation
- Operations: priority-based SLA targets, upcoming/overdue reviews, 24/48/72-hour stale escalations and notifications
- Audit and analytics: review history, admin audit log, date/team-scoped metrics, workload and status charts, and creation trends (up to 366 days)
- GitHub review control tower: admins and team leads connect a GitHub account, choose repositories, sync real pull requests into the queue, filter by provider/repository, open the upstream PR, and see cross-repository overdue/aging/critical hotspots. Sync runs every five minutes and supports up to 2,000 recently updated PRs per selected repository per run.

### Connect GitHub

From **GitHub repositories**, use a fine-grained GitHub personal access token with read-only Repository Metadata and Pull requests access. Select repositories and choose **Sync now**; subsequent syncs run automatically every five minutes. Imported items keep their GitHub link and author, count toward the existing workload/SLA dashboard, and can be assigned through ReviewFlow. GitHub state changes update the imported record. Disconnecting erases the saved token and stops syncing while preserving the imported history. GitHub App/OAuth and webhooks are not included yet; see the [API and security notes](docs/API_DOCUMENTATION.md).

## Commands

Backend (JDK 21 and Maven):

```powershell
cd backend
mvn test
mvn spring-boot:run
```

Frontend (Node 20+):

```powershell
cd frontend
npm ci
npm run dev
```

Vite serves the local development UI on port 8085 and proxies `/api` to `localhost:8086`. Set the backend's `SERVER_PORT=8086` when running it as a separate process. The browser authentication flow uses HttpOnly cookies and an XSRF header; access tokens are not kept in browser local storage.

## Verification record

- Backend `mvn clean test` on JDK 21: passed after adding GitHub import/vault tests; MySQL integration tests remain opt-in and were not run against a live database here.
- Frontend `tsc -b` and Vite production build: passed. Vitest passed after correcting the jest-dom Vitest setup.
- Docker Compose configuration: passed. Docker image build/live API check could not be rerun because Docker Desktop is manually paused on this machine; the earlier Compose startup record predates this GitHub feature and does not verify migration V4.
- The earlier package audit found no production dependency vulnerabilities and six in the full development dependency tree. Re-run `npm audit` before deployment.

See the [implementation checklist](../ReviewFlow%20md%20files/IMPLEMENTATION_PLAN.md), [architecture](docs/ARCHITECTURE.md), [API reference](docs/API_DOCUMENTATION.md), [database design](docs/DATABASE_DESIGN.md), [scoring](docs/REVIEWER_ASSIGNMENT_ALGORITHM.md), and [local setup](docs/LOCAL_SETUP.md).

## Production readiness

This is a hardened application baseline, not production-certified. Before rollout, run MySQL migration/workflow/authz/concurrency tests and the browser/Compose flow in an environment where Docker and the approved frontend native module are available. Configure password-reset email, HTTPS/secure cookies, managed secrets, edge-level throttling and deployment-specific security review.
