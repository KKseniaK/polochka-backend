# Password recovery

The recovery flow is implemented for local testing. Real SMTP delivery and a verified public HTTPS app link have not been connected yet. Email ownership verification is a separate unfinished flow.

## Behaviour

- `POST /auth/password/forgot` accepts `{ "email": "..." }`. Valid known and unknown addresses receive the same generic `202`; this confirms queue admission, not delivery. Disabled delivery or a full queue returns `503`.
- A worker generates a 256-bit random token for a known account. PostgreSQL stores only its SHA-256 hash. V14 adds `password_reset_tokens` and preserves existing users and sessions.
- A new request replaces the previous link. Links expire after 15 minutes, without sliding expiry. The token is carried in the configured link's fragment, never in the API response.
- `POST /auth/password/reset` accepts `{ "token": "...", "password": "..." }`. New passwords follow the registration policy. Success returns `204`: the password changes, the link is consumed and all account sessions are revoked in one transaction.
- Concurrent reset attempts succeed at most once. Login session issuance rechecks the password hash under the same user-row lock, so a login with an old password cannot leave a valid session after reset.
- Invalid, expired and consumed links return a generic `400`. Unknown accounts receive no mail. A delivery exception invalidates that issued link without changing the password. Logs contain only a generic delivery failure message.
- Persistent limits: forgot 20/source/hour and 3/email/15 minutes; reset 20/source/hour and 5/token/15 minutes. `429` includes `Retry-After`. These buckets are independent of login.

The queue is bounded to 100 pending requests and lives in memory. Restart can lose pending work; request a new link. There is no durable outbox, automatic retry or delivery tracking yet. Expired token rows are cleaned opportunistically by the worker. Local files contain working recovery links: keep them private, delete after testing and never attach them to logs or issues. Git ignores `.local-mail/`, `.eml` and local `.env` files.

## Local testing without a mailbox

In the PowerShell session used to start the backend, from the backend directory:

```powershell
$env:MAIL_MODE = 'local'
$env:MAIL_LOCAL_DIRECTORY = Join-Path $PWD '.local-mail'
$env:PASSWORD_RESET_LINK = 'polochka://auth/reset-password'
java -cp 'build/install/polochka/lib/*' io.ktor.server.netty.EngineMain
```

Keep the usual database configuration. Request recovery from Android using an existing test account. Open the newest `.txt` in `.local-mail`; the matching `.eml` is the MIME message. The text file contains the development link. Open it on the emulator with the debug application installed. For emulator launch from PowerShell, pass the link as the `-d` argument to `adb shell am start -a android.intent.action.VIEW -p com.hse.polochka -d '<link from the local file>'`. This command contains a secret; avoid shared shell history and diagnostics.

The custom `polochka://` handler is declared only in the debug manifest. It is a development aid, not a verified production link. Android strictly validates its shape, removes it from the Activity intent and keeps the token only in a ViewModel. Rotation keeps the token but clears password fields; after process death reopen the original link. Successful reset returns to login and clears local account state. No automatic login is performed.

## Real mail configuration (pending connection)

The selected initial provider is Mail.ru. Create a separate project mailbox and an external application password with the send-only permission, following the [official instructions](https://help.mail.ru/mail/login/mailer/). Use the full mailbox address as sender and username; configure `smtp.mail.ru`, port `465`, security `ssl`. The mailbox needs a linked phone to issue this password. Provider limits still apply. See [MAIL_SETUP_RU.md](MAIL_SETUP_RU.md) for the interactive setup; `tools/configure-mail.ps1` defaults to MailRu and also supports `-Provider Yandex`.

Set environment variables in the server environment, without committing credentials:

| Variable | Meaning |
| --- | --- |
| `MAIL_MODE` | `disabled` (default), `local`, or `smtp` |
| `MAIL_FROM` | Project sender email |
| `MAIL_LOCAL_DIRECTORY` | Local test mail directory, default `.local-mail` |
| `PASSWORD_RESET_LINK` | Fixed public HTTPS base URL; no query, fragment or credentials |
| `SMTP_HOST`, `SMTP_PORT` | SMTP endpoint; default port 465 |
| `SMTP_USERNAME`, `SMTP_PASSWORD` | Account and separate application password |
| `SMTP_SECURITY` | `ssl` (default) or `starttls`; plaintext is unsupported |

The SMTP adapter verifies the server identity and uses connection/read/write timeouts. It does not log SMTP exception details. The base URL comes from configuration, never the request Host header. The application does not load `.env` automatically.

Before enabling real mail, provide an owned HTTPS domain, a recovery page that handles the fragment without logging it, and verified Android App Links. The current Android parser accepts only the development scheme, so setting an HTTPS URL on the server alone is insufficient. Real SMTP credentials, delivery, public links and release link opening remain unverified.

## Verification

`tools/verify-backend.ps1` uses an isolated temporary PostgreSQL instance. Tests cover generic responses, local configuration through HTTP and mail files, MIME output, expiry, replacement, one-use and concurrent resets, delivery failure, attempt limits, old/new password login, session revocation and preservation of existing data by migration. Android tests cover link validation, API results and errors, cancellation, opening the reset form and rotation. Actual external mail delivery is outside these tests.

Соберите installDist до ввода SMTP-пароля. Все почтовые ссылки, Android и публичные страницы: EMAIL_VERIFICATION.md и MAIL_LINKS_RELEASE.md.
