# Family authorization review

Current contract: one active family membership per user. The authenticated bearer session supplies the user ID; clients cannot select a family by passing `family_id`, `familyId` or another user ID. Existing tables permit multiple memberships, so the current repositories fail closed when more than one is found instead of selecting an arbitrary family. No existing membership is silently deleted or merged. A database uniqueness migration must accompany any future invitation/join design after auditing existing data.

## Boundaries reviewed

| Operation | Scope |
| --- | --- |
| Family details | Current membership; member email/name returned only for that family |
| Stock list, creation, family catalog search | Current membership's family; global catalog remains shared |
| Stock write-off | Public item ID plus family ID in selection and update |
| Shopping list, creation, history | Current family in SQL |
| Shopping update/delete/move | Public ID plus current family; update also includes family predicate |
| Analytics | Family history and stock selected in SQL; stock events selected only for those stock IDs |
| Recipe availability and ingredient transfer | Shared global recipe, caller's family stock/shopping; favorite belongs to caller |
| Invitations/removal | Owner role; removal constrained to owner's family, self-removal forbidden |

All these operations re-read membership; a valid account session is not evidence of continued family membership. After removal commits, subsequent requests lose the old family's access while `/auth/me` remains valid. The existing `GET /family` behaviour creates a new empty personal family for a user without membership. Creation is serialized on the user row, including invitation-triggered creation, to avoid concurrent creation of multiple personal families. It never copies old family data.

Malformed path identifiers return `400` after authentication, invalid sessions `401`, insufficient role/self-removal `403`, and unknown/foreign objects `404`. Bulk move skips IDs not belonging to the current family and returns only processed items, preserving the existing bulk API contract.

## Verification and limitations

`FamilyAccessIntegrationTest` uses temporary PostgreSQL and real HTTP routes to check foreign read leakage, supplied family identifiers, known foreign item IDs for mutation/deletion/transfer, roles, removal using a still-valid session, ambiguous membership, bad IDs versus invalid sessions, and concurrent personal-family creation. Concurrent mutation/idempotency of purchases belongs to block 3 and is not claimed complete by this authorization review.

The revocation guarantee covers requests whose membership check starts after removal commits. An already authorized in-flight transaction can finish; cancellation/strict serialization of every in-flight family operation is not implemented. Data previously downloaded to another device cannot be remotely erased by a database membership change. Android membership/cache synchronization and the complete invitation acceptance flow remain open.

## RLS decision

Keep explicit repository SQL scopes and HTTP regression tests as the current enforcement layer. Defer PostgreSQL Row-Level Security until deployment roles and transaction identity are ready. RLS is an additional layer, not enabled by this change. PostgreSQL documents that superusers/BYPASSRLS bypass it, and table owners normally bypass it as well: [official RLS documentation](https://www.postgresql.org/docs/current/ddl-rowsecurity.html).

Prerequisites before enabling RLS: a separate non-owner application role without BYPASSRLS, separate migration role, transaction-local caller identity, policies for both reads and writes (including indirect event tables), and pooled-connection tests proving that identity never leaks into the next request and missing identity denies access. The local default `postgres` configuration is not a production role configuration. Reassess this at block 5 deployment; no production RLS protection is claimed now.
