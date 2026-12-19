package com.hse.recipes

import com.hse.i18n.ServiceText
import com.hse.database.FamiliesTable
import com.hse.database.CatalogItemsTable
import com.hse.database.FavoriteRecipesTable
import com.hse.database.MembershipsTable
import com.hse.database.NameItemsTable
import com.hse.database.RecipeIngredientsTable
import com.hse.database.RecipeStepsTable
import com.hse.database.RecipeTagsTable
import com.hse.database.RecipesTable
import com.hse.database.ShoppingItemsTable
import com.hse.database.StockItemsTable
import com.hse.database.TagsTable
import com.hse.database.UserPreferencesTable
import com.hse.database.UserRestrictionsTable
import java.util.UUID
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.insertIgnore
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

class RecipeRepository {

    fun getRecipes(userId: UUID): List<RecipeResponse> =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction emptyList()
            val context = buildAvailabilityContext(userId, familyId)

            RecipesTable
                .selectAll()
                .where { RecipesTable.scope eq "global" }
                .map { it.toResponse(context, includeDetails = false) }
                .sortedWith(
                    compareBy<RecipeResponse> { it.hasPreferenceConflict }
                        .thenByDescending { it.tagIds.count(context.likedTagCodes::contains) }
                        .thenByDescending { it.canCook }
                        .thenBy { it.title.lowercase() }
                        .thenBy { it.id }
                )
        }

    fun getRecipe(userId: UUID, publicId: Int): RecipeResponse? =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction null
            val context = buildAvailabilityContext(userId, familyId)
            val recipe = RecipesTable
                .selectAll()
                .where { (RecipesTable.publicId eq publicId) and (RecipesTable.scope eq "global") }
                .firstOrNull()
                ?: return@transaction null
            val updatedContext = context.copy(favoriteRecipeIds = getFavoriteRecipeIds(userId))
            recipe.toResponse(updatedContext, includeDetails = true)
        }

    fun addMissingToShopping(userId: UUID, publicId: Int): MissingToShoppingResponse? =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction null
            // Serialize recipe transfers within one family, including different recipes/users.
            FamiliesTable.selectAll().where { FamiliesTable.id eq familyId }.forUpdate().firstOrNull()
                ?: return@transaction null
            if (findFamilyId(userId) != familyId) return@transaction null
            val context = buildAvailabilityContext(userId, familyId)
            val recipe = RecipesTable
                .selectAll()
                .where { (RecipesTable.publicId eq publicId) and (RecipesTable.scope eq "global") }
                .firstOrNull()
                ?: return@transaction null

            val missingIngredients = getIngredients(recipe[RecipesTable.id], context)
                .filter { it.kind == KIND_PRODUCT && it.isRequiredForAvailability && !it.isAvailable }

            val existingShoppingTitles = ShoppingItemsTable
                .selectAll()
                .where {
                    (ShoppingItemsTable.familyId eq context.familyId) and
                        (ShoppingItemsTable.status inList listOf("active", "bought"))
                }
                .map { it[ShoppingItemsTable.title].normalizeShoppingTitle() }
                .toSet()

            val ingredientsToAdd = missingIngredients
                .distinctBy { it.name.normalizeShoppingTitle() }
                .filterNot { it.name.normalizeShoppingTitle() in existingShoppingTitles }

            ingredientsToAdd.forEach { ingredient ->
                ShoppingItemsTable.insert { row ->
                    row[ShoppingItemsTable.id] = UUID.randomUUID()
                    row[ShoppingItemsTable.familyId] = context.familyId
                    row[ShoppingItemsTable.createdByUserId] = userId
                    row[ShoppingItemsTable.title] = ingredient.name
                    row[ShoppingItemsTable.status] = "active"
                    row[ShoppingItemsTable.boughtByUserId] = null
                    row[ShoppingItemsTable.deletedByUserId] = null
                    row[ShoppingItemsTable.version] = 1
                }
            }

            MissingToShoppingResponse(addedCount = ingredientsToAdd.size)
        }

    fun setFavorite(userId: UUID, publicId: Int, isFavorite: Boolean): RecipeResponse? =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction null
            val context = buildAvailabilityContext(userId, familyId)
            val recipe = RecipesTable
                .selectAll()
                .where { (RecipesTable.publicId eq publicId) and (RecipesTable.scope eq "global") }
                .firstOrNull()
                ?: return@transaction null
            val recipeId = recipe[RecipesTable.id]

            if (isFavorite) {
                // The unique (user, recipe) constraint handles simultaneous retries atomically.
                FavoriteRecipesTable.insertIgnore { row ->
                    row[FavoriteRecipesTable.id] = UUID.randomUUID()
                    row[FavoriteRecipesTable.userId] = userId
                    row[FavoriteRecipesTable.recipeId] = recipeId
                }
            } else {
                FavoriteRecipesTable.deleteWhere {
                    (FavoriteRecipesTable.userId eq userId) and (FavoriteRecipesTable.recipeId eq recipeId)
                }
            }

            val updatedContext = context.copy(favoriteRecipeIds = getFavoriteRecipeIds(userId))
            recipe.toResponse(updatedContext, includeDetails = true)
        }

    private fun ResultRow.toResponse(context: AvailabilityContext, includeDetails: Boolean): RecipeResponse {
        val recipeId = this[RecipesTable.id]
        val tagCodes = getTagCodes(recipeId)
        val ingredients = getIngredients(recipeId, context)
        val missingCount = ingredients.count {
            it.kind == KIND_PRODUCT && it.isRequiredForAvailability && !it.isAvailable
        }
        val canCook = missingCount == 0
        val hasConflict = tagCodes.any(context.restrictedTagCodes::contains)

        return RecipeResponse(
            id = this[RecipesTable.publicId].toString(),
            title = this[RecipesTable.title],
            description = this[RecipesTable.description],
            time = this[RecipesTable.cookingTimeMinutes]?.let { ServiceText.text("duration.minutes", it) },
            category = tagCodes.firstOrNull() ?: "recipe",
            imageKey = this[RecipesTable.imageKey],
            status = when {
                canCook -> ServiceText.text("recipe.available")
                missingCount == 1 -> ServiceText.text("recipe.missing.one")
                missingCount in 2..4 -> ServiceText.text("recipe.missing.few", missingCount)
                else -> ServiceText.text("recipe.missing.many", missingCount)
            },
            canCook = canCook,
            tagIds = tagCodes,
            ingredients = if (includeDetails) ingredients else emptyList(),
            steps = if (includeDetails) getSteps(recipeId) else emptyList(),
            missingCount = missingCount,
            hasStorageProducts = context.hasStorageProducts,
            hasPreferenceConflict = hasConflict,
            isFavorite = recipeId in context.favoriteRecipeIds,
        )
    }

    private fun getIngredients(recipeId: UUID, context: AvailabilityContext): List<RecipeIngredientResponse> =
        RecipeIngredientsTable
            .leftJoin(CatalogItemsTable)
            .selectAll()
            .where { RecipeIngredientsTable.recipeId eq recipeId }
            .orderBy(RecipeIngredientsTable.position)
            .map { row ->
                val kind = row[RecipeIngredientsTable.ingredientKind]
                val catalogItemId = row[RecipeIngredientsTable.catalogItemId]
                val required = row[RecipeIngredientsTable.isRequiredForAvailability]
                RecipeIngredientResponse(
                    id = row[RecipeIngredientsTable.id].toString(),
                    name = if (catalogItemId == null) {
                        row[RecipeIngredientsTable.note] ?: ServiceText.text("recipe.ingredient")
                    } else {
                        row[CatalogItemsTable.name]
                    },
                    amount = row[RecipeIngredientsTable.displayAmount] ?: row[RecipeIngredientsTable.note] ?: "",
                    kind = kind,
                    // Pantry/spice ingredients are shown neutrally and never block recipe availability.
                    isAvailable = kind != KIND_PRODUCT || !required || catalogItemId in context.availableCatalogItemIds,
                    isRequiredForAvailability = required,
                )
            }

    private fun getSteps(recipeId: UUID): List<RecipeStepResponse> =
        RecipeStepsTable
            .selectAll()
            .where { RecipeStepsTable.recipeId eq recipeId }
            .orderBy(RecipeStepsTable.stepOrder)
            .map {
                RecipeStepResponse(
                    id = it[RecipeStepsTable.id].toString(),
                    stepNumber = it[RecipeStepsTable.stepOrder],
                    text = it[RecipeStepsTable.instructionText],
                )
            }

    private fun getTagCodes(recipeId: UUID): List<String> {
        val tagIds = RecipeTagsTable.selectAll()
            .where { RecipeTagsTable.recipeId eq recipeId }
            .map { it[RecipeTagsTable.tagId] }
        if (tagIds.isEmpty()) return emptyList()
        return TagsTable.selectAll()
            .where { TagsTable.id inList tagIds }
            .map { it[TagsTable.code] }
    }

    private fun buildAvailabilityContext(userId: UUID, familyId: UUID): AvailabilityContext {
        val activeNameIds = StockItemsTable.selectAll()
            .where { (StockItemsTable.familyId eq familyId) and (StockItemsTable.status eq "active") }
            .map { it[StockItemsTable.nameItemId] }

        val stockNames = if (activeNameIds.isEmpty()) {
            emptySet()
        } else {
            NameItemsTable.selectAll()
                .where { NameItemsTable.id inList activeNameIds }
                .map { it[NameItemsTable.name].normalizeName() }
                .toSet()
        }

        val availableCatalogItemIds = if (stockNames.isEmpty()) {
            emptySet()
        } else {
            CatalogItemsTable.selectAll()
                .filter { catalogItem ->
                    val catalogName = catalogItem[CatalogItemsTable.normalizedName].normalizeName()
                    stockNames.any { stockName -> stockName == catalogName || stockName.startsWith("$catalogName ") }
                }
                .map { it[CatalogItemsTable.id] }
                .toSet()
        }

        val likedTagIds = UserPreferencesTable.selectAll()
            .where { UserPreferencesTable.userId eq userId }
            .map { it[UserPreferencesTable.tagId] }

        val restrictedTagIds = UserRestrictionsTable.selectAll()
            .where { UserRestrictionsTable.userId eq userId }
            .map { it[UserRestrictionsTable.tagId] }

        return AvailabilityContext(
            familyId = familyId,
            availableCatalogItemIds = availableCatalogItemIds,
            hasStorageProducts = activeNameIds.isNotEmpty(),
            likedTagCodes = getCodesForTags(likedTagIds),
            restrictedTagCodes = getCodesForTags(restrictedTagIds),
            favoriteRecipeIds = getFavoriteRecipeIds(userId),
        )
    }

    private fun getFavoriteRecipeIds(userId: UUID): Set<UUID> =
        FavoriteRecipesTable.selectAll()
            .where { FavoriteRecipesTable.userId eq userId }
            .map { it[FavoriteRecipesTable.recipeId] }
            .toSet()

    private fun getCodesForTags(tagIds: List<UUID>): Set<String> {
        if (tagIds.isEmpty()) return emptySet()
        return TagsTable.selectAll()
            .where { TagsTable.id inList tagIds }
            .map { it[TagsTable.code] }
            .toSet()
    }

    private fun findFamilyId(userId: UUID): UUID? =
        MembershipsTable.selectAll()
            .where { MembershipsTable.userId eq userId }
            .limit(2).toList().singleOrNull()
            ?.get(MembershipsTable.familyId)

    private fun String.normalizeName(): String = trim().lowercase()

    private fun String.normalizeShoppingTitle(): String =
        trim()
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .replace(Regex("\\s+\\d+(?:[.,]\\d+)?\\s*(шт\\.?|г|гр|кг|мл|л)$"), "")

    private data class AvailabilityContext(
        val familyId: UUID,
        val availableCatalogItemIds: Set<UUID>,
        val hasStorageProducts: Boolean,
        val likedTagCodes: Set<String>,
        val restrictedTagCodes: Set<String>,
        val favoriteRecipeIds: Set<UUID>,
    )

    private companion object {
        const val KIND_PRODUCT = "product"
    }
}
