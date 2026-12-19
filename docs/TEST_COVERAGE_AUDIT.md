# Test inventory — 2026-12-20

Static inventory counts @Test methods, not assertions or branches. Tests were not rerun for this audit. Classification is by dependencies, including mixed test classes.

| Category | Methods |
| --- | ---: |
| Backend isolated logic/resource tests | 13 |
| Backend Ktor HTTP integration without PostgreSQL | 4 |
| Backend PostgreSQL integration, including HTTP and migration tests | 56 |
| Android local JVM tests | 23 |
| Android instrumented tests | 53 |
| Total | 149 |

Backend unit breakdown: CredentialPolicy 4, MailCheck 3 (fake mail sender), MessageContract 2, RequestLanguage 2, SecurityHttp 2. HTTP-only: MailLinkPages 2, RequestLanguage 1, SecurityHttp 1. Remaining backend tests use PostgreSQL. There are 18 backend test files, 8 Android JVM files and 15 instrumented files.

Two Android generator examples are included in totals: ExampleUnitTest (arithmetic) and ExampleInstrumentedTest (package name). Excluding them leaves 147 product tests. Of the 53 instrumented methods, 3 are live-backend checks (MailLiveFlowTest 2, FamilyOwnershipLiveTest 1), gated by the isolated .mailtest package and bridge arguments; an ordinary connected test run can skip these. Most remaining instrumented tests exercise Android storage/repositories/ViewModels or UI with fake services, not the complete production stack.

Latest available backend XML reports show 73 passed tests. Android JVM reports show 23 passed tests from 2026-12-13. There is no claim of a fresh full 53-test Android run or a measured coverage percentage.

## Priority gaps before Compose

- Input boundaries for stock quantity and dates, purchase titles and recipe identifiers: zero/negative/oversized/non-numeric amounts, unsupported units, oversized strings and timestamps. StorageRepository.parseAmount currently extracts a positive substring or silently uses 1; tests do not define the intended contract.
- Forced mid-transaction failures during purchase-to-stock transfer and write-off: assert complete rollback of purchase state, stock, versions and event history, rather than only successful concurrent operations.
- Broader mutation matrix: two different actors for purchase check/delete, concurrent transfer versus write-off, HTTP conflict responses after actual races. Current shopping race test uses one actor and exercises repositories directly; HTTP route/access checks exist separately.
- Request retry after a response is lost: creates of new purchases/stock have no general idempotency key. Recipe transfers deduplicate active/bought titles, but manual creation is outside that family lock. Decide the API contract before treating every repeated create as invalid.
- Analytics numeric correctness: fixture-based expected counts, month/timezone boundaries, percentages, empty data and price assumptions. Current analytics coverage checks family isolation and translated labels, not the complete calculations.

## Deferred acceptance and client coverage

- End-to-end purchase -> stock -> write-off -> history from two clients is not automated; current live flows focus on mail/accounts/family ownership. Add client checks alongside Compose migration rather than rebuilding the XML test suite now.
- Actual SMTP delivery, release HTTPS/App Links, trusted proxy rate-limit behavior, deploy-time DB roles and backup restoration require the deployed environment. In-memory mail queue crash/restart behavior needs an explicit delivery guarantee; enqueue success is not delivery.
- Notification tests cover scheduling logic and selected live worker flows, not a sustained physical-device matrix for Doze, reboot, battery restrictions, network outages and timezone changes. Remote family push remains unfinished functionality.
- No iOS test suite yet; KMP migration is pending. No full coverage percentage or CI gate is established by this inventory.
