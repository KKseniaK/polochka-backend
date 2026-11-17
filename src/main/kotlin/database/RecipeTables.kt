package com.hse.database

import org.jetbrains.exposed.sql.Table

object RecipesTable : Table("recipes") {
    val id = uuid("id")
    val publicId = integer("public_id")
    val familyId = uuid("family_id").references(FamiliesTable.id).nullable()
    val title = text("title")
    val description = text("description").nullable()
    val scope = text("scope")
    val isReadonly = bool("is_readonly")
    val cookingTimeMinutes = integer("cooking_time_minutes").nullable()
    val servings = integer("servings").nullable()
    val difficulty = text("difficulty").nullable()
    val imageKey = text("image_key").nullable()

    override val primaryKey = PrimaryKey(id)
}

object RecipeTagsTable : Table("recipe_tags") {
    val recipeId = uuid("recipe_id").references(RecipesTable.id)
    val tagId = uuid("tag_id").references(TagsTable.id)

    override val primaryKey = PrimaryKey(recipeId, tagId)
}

object RecipeIngredientsTable : Table("recipe_ingredients") {
    val id = uuid("id")
    val recipeId = uuid("recipe_id").references(RecipesTable.id)
    val nameItemId = uuid("name_item_id").references(NameItemsTable.id).nullable()
    val catalogItemId = uuid("catalog_item_id").references(CatalogItemsTable.id).nullable()
    val quantity = decimal("quantity", precision = 12, scale = 3).nullable()
    val unitId = uuid("unit_id").references(MeasurementUnitsTable.id).nullable()
    val note = text("note").nullable()
    val displayAmount = text("display_amount").nullable()
    val ingredientKind = text("ingredient_kind")
    val isRequiredForAvailability = bool("is_required_for_availability")
    val position = integer("position").nullable()

    override val primaryKey = PrimaryKey(id)
}

object RecipeStepsTable : Table("recipe_steps") {
    val id = uuid("id")
    val recipeId = uuid("recipe_id").references(RecipesTable.id)
    val stepOrder = integer("step_order")
    val instructionText = text("instruction_text")

    override val primaryKey = PrimaryKey(id)
}

object FavoriteRecipesTable : Table("favorite_recipes") {
    val id = uuid("id")
    val userId = uuid("user_id").references(UsersTable.id)
    val recipeId = uuid("recipe_id").references(RecipesTable.id)

    override val primaryKey = PrimaryKey(id)
}
