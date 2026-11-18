# Development round two baseline

## Checkpoint

Baseline commit before development round two: `85133f9`.
Block 1 completed on 19 November 2026. Authentication work continues in `auth/session-hardening`.

## Verified

- `clean build --no-configuration-cache` passed against an isolated PostgreSQL 17 container.
- All four server tests passed: the original root endpoint integration test and three security regression tests.
- Flyway applied all 11 migrations successfully to an empty database. The temporary test container was removed afterward.
- The existing local database was not modified by this clean-database verification.
- Earlier read-only checks against the running local server succeeded for login, current user, profile, onboarding, family, storage, shopping items/history, recipes and analytics. Anonymous requests to protected endpoints returned 401.

## Repeat the backend verification

Requirements: Java 21 and Docker Desktop running with Linux containers. Docker downloads the official `postgres:17` image if absent.

From the repository directory in PowerShell:

```powershell
.\tools\verify-backend.ps1
```

The script creates a temporary database with a generated password on a random localhost port, runs the full build, removes the container and restores the caller's database environment variables. It never needs the password of the developer's database. Gradle test reports are written to `build/reports/tests/test/index.html`.

For a manually configured database, set `DB_URL`, `DB_USER` and `DB_PASSWORD` locally before running Gradle. Treat full application tests as integration tests: startup runs Flyway migrations.

## Configuration review

Current application.conf uses environment overrides for database URL, user and password. The password default is empty. No private-key or selected common access-token signatures were found in tracked files. The reachable configuration history contains a placeholder database password assignment. These focused checks do not constitute an exhaustive secret or penetration audit.

## Included security fixes

- Internal exception details remain in server logs, while clients receive generic 500 responses.
- Bad requests receive 400 and coroutine cancellation propagates.
- Bearer scheme matching works consistently regardless of capitalization.
- Malformed and empty stored BCrypt hashes fail authentication without producing 500.

## Open work after block 1

- Persistent sessions, expiry and server-side revocation/logout.
- Login throttling, request validation and password recovery.
- Isolation tests with two families.
- Invitation acceptance and delivery. Current invitation links use `polochka.local`.
- Client-only tags/preferences API declarations have no matching server routes. Profile screens currently use onboarding instead.
- HTTPS and deployment configuration.

The separately running local server has not been restarted with these source changes. Successful automated tests do not establish that every mobile scenario or upgrade from an older database is correct.
