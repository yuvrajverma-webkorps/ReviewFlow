# Local setup

## Docker Desktop

1. Start Docker Desktop with the Linux container engine.
2. Ensure the repository-root `.env` has a Base64-encoded JWT key of at least 32 random bytes and unique local MySQL passwords. Set `COOKIE_SECURE=true` behind HTTPS.
3. Run `docker compose up --build -d` from the repository root.
4. Browse to `http://localhost:8085`; API health: `http://localhost:8086/actuator/health`.
5. Stop the stack with `docker compose down` (the database volume is preserved).

Compose builds both application images inside Linux containers; Python, Maven, Node.js, and npm are not required on the Windows host. The Compose project name is fixed to `project1` to reuse the existing ReviewFlow stack and named database volume. Host ports bind to loopback and default to web 8085, API 8086, MySQL 3010, and Redis 6380. Change the matching `REVIEWFLOW_*_PORT` values in `.env` if a port is already in use. Docker named-pipe access is controlled by Windows; if access is denied, ask an administrator to review membership in the `docker-users` group.

MySQL readiness is checked with `mysqladmin ping`, with a 30-second startup grace period. If it remains unhealthy, inspect `docker compose logs --tail=150 mysql` before changing or removing the database volume.

## GitHub repository integration

An admin or team lead opens **GitHub repositories**, supplies a fine-grained GitHub personal access token with read-only Repository Metadata and Pull requests access, selects repositories, then presses **Sync now**. The backend validates the token, encrypts it at rest, and syncs selected repositories every five minutes. Set a separate `GITHUB_TOKEN_ENCRYPTION_KEY` in `.env` for production-like use and keep it stable while connections exist; if omitted, `JWT_SECRET` is used for local compatibility. Changing the active encryption key requires reconnecting the accounts. The current polling integration does not use webhooks and imports at most 2,000 most recently updated PRs per repository per sync.

## IntelliJ IDEA

Open the Project1 root and reload `backend/pom.xml` as a Maven project if it is not imported. Use **ReviewFlow - Docker Compose** to build/start all services, or **ReviewFlow - Spring Boot** to run `com.reviewflow.ReviewFlowApplication` directly in IntelliJ. The Spring Boot profile reads the ignored root `.env` as Spring properties and uses the local MySQL (3010) and Redis (6380) connections. Start those dependencies with `docker compose up -d mysql redis`; stop the Compose backend using `docker compose stop backend` if it already occupies API port 8086. The frontend can remain in Compose at port 8085. Project language level is Java 21; the installed Java 25 IDE SDK is retained, and the container build uses Java 21. Stop the full stack with `docker compose down` when finished.

## Separate processes

Run MySQL 8 on port 3010 and Redis on port 6380. In `backend`, install JDK 21/Maven, configure `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, and `JWT_SECRET`, then use `mvn spring-boot:run` (the API defaults to 8086). In `frontend`, install Node 20+ and npm, then run `npm ci` and `npm run dev`; Vite serves the UI on port 8085 and proxies API requests to 8086.

Use the local demo accounts listed in README. The demo password is `ReviewFlow!2026`; change it before using a shared environment. The initial seed does not overwrite an existing user table.

## Automated checks

Backend unit tests run with `cd backend; mvn clean test`. A MySQL migration/seed integration test also runs when `REVIEWFLOW_IT_JDBC_URL` is set to a dedicated disposable MySQL database URL; optional credentials are `REVIEWFLOW_IT_JDBC_USERNAME` and `REVIEWFLOW_IT_JDBC_PASSWORD`. That test applies Flyway migrations to the supplied database, so do not point it at a database containing data you need.

Frontend static types: `cd frontend; node ./node_modules/typescript/bin/tsc -b`. Frontend component tests and the Vite production bundle use `npm test` and `npm run build`; Windows Application Control currently blocks Rollup's native module on this host.
