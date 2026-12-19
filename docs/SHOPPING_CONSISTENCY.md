# Shopping and stock consistency

Protected operations derive the family from the current user. Mutations lock the shopping row before checking its version and terminal status. Authors retain their existing permissions, but must now supply the current version too. A stale mutation returns the existing 409 conflict response; deleted or transferred purchases cannot be revived by a late update.

Bulk transfer locks distinct public IDs in ascending order, skips terminal/foreign/missing items, and creates stock and history in the same transaction. Retrying a completed transfer returns no newly processed items. Deletion with bought_to_storage uses the same row lock; failure to create stock rolls back deletion and history. Mutation responses contain the new version.

Full stock write-off locks the stock row and only transitions an active item. A repeated write-off returns the existing 404 product_not_found response and creates no additional negative event. This does not add partial write-off or stock editing.

ShoppingConsistencyIntegrationTest uses a temporary PostgreSQL database to check opposite-order concurrent bulk transfers, duplicate request IDs, stale author updates, terminal purchases, the two transfer paths racing, and concurrent/repeated full write-off.

Scope: these checks protect existing item mutations. Retried create requests and recipe-to-shopping requests do not yet have a general idempotency key. Membership revocation retains the in-flight transaction limitations documented in FAMILY_ACCESS.md.
