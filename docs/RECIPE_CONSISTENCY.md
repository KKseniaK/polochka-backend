# Recipe consistency

Recipe list/details, favorite mutation and missing-to-shopping endpoints retain their current HTTP paths and response fields. The Android RecipesApi and DTOs match these server operations.

Favorite insertion uses PostgreSQL ON CONFLICT DO NOTHING against the existing unique (user_id, recipe_id) constraint. Simultaneous requests to set the favorite flag true do not throw a uniqueness error. Favorite state remains personal; repeated false requests safely delete the user's own row. Opposite concurrent true/false requests have no client-order guarantee.

Missing-to-shopping serializes recipe transfers on the current family row and rechecks membership after acquiring the lock. The transaction recalculates availability and existing active/bought shopping titles, deduplicates ingredients by the existing normalized-title rule and inserts only missing required products. Different users or different recipes in the same family share this boundary. Other families proceed independently. addedCount reports newly inserted rows; repeating a completed transfer returns zero while those purchases remain active/bought.

Scope: quantities are not summed or compared to recipe servings. Removing/transferring a purchase permits a later recipe action to add that ingredient again if stock does not make it available. A concurrent manual shopping creation does not take this family lock, so this is not a universal deduplication guarantee for every create endpoint. Recipe ranking and recommendation logic are unchanged.

RecipeConsistencyIntegrationTest covers shared ingredients in different recipes, two family members, repeated ingredient rows, current stock, optional/pantry ingredients, isolated families, concurrent favorite retries, independent favorites, repeat removal, and the HTTP list/details/favorite/transfer contract.
