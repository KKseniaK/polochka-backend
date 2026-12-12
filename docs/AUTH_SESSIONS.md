# Persistent authentication sessions

Login and registration return an opaque bearer token in the existing AuthResponse format. Tokens contain 32 random bytes encoded as unpadded base64url. Migration V12 adds auth_sessions with a SHA-256 token hash, user ID, creation time and expiry time. The bearer token itself is never stored in the database.

Sessions survive a backend restart. The default absolute lifetime is 30 days from issue, configurable through SESSION_LIFETIME_DAYS (1–365). Requests do not extend this deadline. An expired, unknown or revoked session receives 401 from protected endpoints.

POST /auth/logout revokes the token from the Authorization header. It returns 204, including when a validly formatted token has already been revoked. Missing or malformed Bearer headers return 401. Other sessions belonging to the same user remain active.

Upgrade requires one new login for sessions issued by the old in-memory implementation. Those sessions cannot be recovered from PostgreSQL because they were never stored there. V12 preserves existing users, password hashes and recipes.

Android clears its local session immediately on logout and then attempts server revocation. If the server cannot confirm it, the application displays a message. That remote session can remain usable until expiry. There is currently no queued retry after the application closes.

Expired rows remain in auth_sessions until a maintenance cleanup is added. Tokens are rejected by expiry regardless of whether those rows have been deleted.

## Verification

Run tools/verify-backend.ps1 from PowerShell with Docker Desktop and Java 21. Tests cover application restart, independent device sessions, logout/retry, expiry at the deadline, hashing, unknown tokens and migration from V11 with existing users and recipes.

Protected Android storage uses AES-GCM with a 256-bit Android Keystore key and a fresh IV per write. Existing plaintext preferences are migrated during reading. The session preferences file is excluded from cloud backup and device transfer. Instrumented tests cover storage, migration, corruption, IV uniqueness, restoration and online/offline logout.

Password recovery and session revocation on recovery are implemented for local testing; see [PASSWORD_RECOVERY.md](PASSWORD_RECOVERY.md). Cross-family authorization tests and production mail/link connection remain unfinished work in block 2. TLS is required before remote deployment.

## Credential rules

Only email/password authentication is in scope. Ordinary unquoted ASCII email addresses (including plus tags and punycode domains) are trimmed and lowercased with Locale.ROOT. Limits are 254 characters overall and 64 in the local part. An address passing this syntax check is not yet verified as owned by the user. Email verification remains pending.

New registration passwords require at least 15 Unicode code points and at most 72 UTF-8 bytes, the existing BCrypt algorithm's input limit. Spaces and passphrases are supported. NUL, malformed UTF-16 and all-whitespace passwords are rejected. BCrypt cost is explicitly 10. Existing short passwords can still log in; passwords exceeding the supported byte boundary are rejected rather than silently truncated. Display names require 1–80 code points after trimming, without control characters.

Android and server currently have matching pure Kotlin CredentialPolicy implementations and boundary tests. During KMP migration they should move to a shared contract. The server always validates independently of the client. Unknown valid addresses receive a dummy BCrypt check before a generic 401, reducing the lookup timing difference. This does not promise indistinguishable timing in every failure case.

## Persistent attempt limits

V13 adds auth_rate_limits. Login allows 60 requests per peer per minute and 10 per normalized email per 15 minutes. Registration allows 20 requests per peer per hour and 5 per valid normalized email per hour. These limits count admitted requests, including successes. Rejections return 429 and a Retry-After duration in seconds. Android shows a localized message without clearing an existing session.

Source admission happens before reading the DTO, and email admission before password hashing/verification. Buckets are hashed from a scoped key and identity; no raw email or peer IP is written to this table. Hashing is not anonymization. A row lock makes concurrent admissions atomic across instances sharing PostgreSQL. The first request anchors the window, blocked requests do not extend it, and expired rows are re-used. Opportunistic cleanup once per minute removes rows whose windows ended at least a day ago; idle servers perform no cleanup until a later request.

Peer identity uses request.local.remoteHost. Untrusted X-Forwarded-For headers are ignored. Before placing the application behind a reverse proxy, configure trusted proxy boundaries deliberately; otherwise users behind that proxy share its source bucket. Limits are currently code defaults, not an adaptive anti-abuse system. An attacker knowing an email can temporarily exhaust its login quota; account recovery must remain independently available when it is implemented. No permanent account lockout is introduced.

Recovery now has independent persistent source/email/token limits documented in PASSWORD_RECOVERY.md. Verification and invitation rate limits are still pending their actual routes. Merely reserving policies does not protect an unimplemented flow. Tests exercise bad credentials, legacy login, Retry-After, persistence across limiter recreation, expiry and concurrent attempts against temporary PostgreSQL.


## Shared session boundary

Protected routes must be registered inside `sessionProtected { ... }`. The Ktor Authentication provider validates the bearer token against persistent sessions before the handler receives a request body. Missing, invalid, expired or revoked sessions return the common JSON error `401 invalid_token`. `call.sessionUserId()` reads the validated principal and does not query the session again; calling it outside the protected group fails instead of trusting a supplied token.

Profile, onboarding, family, storage, shopping, recipes, analytics, account management and authenticated email operations use this boundary. Family membership, ownership, entity access and password confirmation remain separate checks. Public registration/login, password recovery, one-time email confirmation and browser mail pages remain accessible without a session. Logout intentionally remains idempotent and only revokes the supplied token, including an already revoked token.

When adding protected endpoints, place them inside a protected group; unrelated routes are not automatically protected. SessionRoutingIntegrationTest verifies a handler with no session lookup, the principal, invalid/expired/revoked tokens, the protected route groups and public mail pages. Existing access tests cover family boundaries and ownership.
