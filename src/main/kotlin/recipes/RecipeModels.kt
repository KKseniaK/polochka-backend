package com.hse.recipes

import kotlinx.serialization.Serializable

@Serializable
data class RecipeResponse(
    val id: String,
    val title: String,
    val description: String?,
    val time: String?,
    val category: String?,
    val imageKey: String?,
    val status: String,
    val canCook: Boolean,
    val tagIds: List<String>,
    val ingredients: List<RecipeIngredientResponse> = emptyList(),
    val steps: List<RecipeStepResponse> = emptyList(),
    val isFavorite: Boolean = false,
    val missingCount: Int,
    val hasStorageProducts: Boolean,
    val hasPreferenceConflict: Boolean,
)

@Serializable
data class RecipeIngredientResponse(
    val id: String,
    val name: String,
    val amount: String,
    val kind: String,
    val isAvailable: Boolean,
    val isRequiredForAvailability: Boolean,
)

@Serializable
data class RecipeStepResponse(
    val id: String,
    val stepNumber: Int,
    val text: String,
)

@Serializable
data class MissingToShoppingResponse(
    val addedCount: Int,
)

@Serializable
data class FavoriteRecipeRequest(
    val isFavorite: Boolean,
)
