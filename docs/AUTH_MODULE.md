# Authentication module boundary

`auth.configureAuth()` is the composition point called by `configureRouting()`. It owns registration/login/me/logout routes, the shared admission limiter and password recovery/email verification configuration and lifecycle. Other feature routes stay outside this composition point and use the security session lookup to identify their caller.

The module remains inside the Ktor application with the existing PostgreSQL transaction boundary. There is no separate auth server or new network dependency. Database configuration/migrations run before route composition; token lifetime is configured there. Password hashing and persistent session storage are security services used by the auth repositories. The shared mail adapter serves recovery and email verification; family invitations also reuse it without embedding SMTP in route handlers.

The ordinary HTTP integration tests now exercise this composition point through `configureRouting`, including persistent sessions, limits, password recovery and family access. The dedicated password-recovery fault-injection tests can still compose their own sender and routes.

Email confirmation is implemented server-side with a separate token table, versioned account snapshot and admission scopes; see EMAIL_VERIFICATION.md. Android confirmation UI, verified-only family invitations and safe email change are implemented; public HTTPS/release delivery still needs deployment acceptance. Recovery tokens cannot be used as verification tokens.

Account management also owns password-confirmed deactivation with session/link revocation and atomic family succession; FAMILY_OWNERSHIP.md describes the retained anonymized account row and shared content.
