package com.hse.shopping

import kotlinx.serialization.Serializable

@Serializable
data class ShoppingItemResponse(
    val id: Int,
    val title: String,
    val isChecked: Boolean,
    val version: Int,
    val createdByUserId: String,
    val createdByUserName: String,
    val familyActionState: String,
)

@Serializable
data class CreateShoppingItemRequest(
    val title: String,
)

@Serializable
data class UpdateShoppingItemRequest(
    val isChecked: Boolean,
    val version: Int,
)

@Serializable
data class DeleteShoppingItemRequest(
    val reason: String,
    val version: Int,
)

@Serializable
data class MoveShoppingToStorageRequest(
    val itemIds: List<Int>,
)

@Serializable
data class ShoppingHistoryResponse(
    val id: Int,
    val date: String,
    val items: List<String>,
)

@Serializable
data class ShoppingConflictResponse(
    val code: String,
    val message: String,
    val item: ShoppingItemResponse? = null,
)
