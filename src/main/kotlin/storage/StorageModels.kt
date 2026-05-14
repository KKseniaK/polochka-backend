package com.hse.storage

import kotlinx.serialization.Serializable

@Serializable
data class StorageProductResponse(
    val id: Int,
    val name: String,
    val amount: String,
    val tagIds: List<String>,
    val imageKey: String?,
    val addedAtMillis: Long,
    val expirationAtMillis: Long?,
    val isWrittenOff: Boolean,
)

@Serializable
data class CreateStorageProductRequest(
    val name: String,
    val amount: String,
    val tagIds: List<String>,
    val expirationAtMillis: Long?,
)

@Serializable
data class WriteOffStorageProductRequest(
    val reason: String,
)

@Serializable
data class StorageEventResponse(
    val productId: Int,
    val eventType: String,
    val happenedAtMillis: Long,
    val reason: String,
    val userId: String? = null,
    val userName: String? = null,
    val productName: String? = null,
    val category: String? = null,
    val quantity: Int = 1,
    val estimatedPriceRub: Int = 0,
)

@Serializable
data class CatalogSuggestionResponse(
    val id: String,
    val name: String,
    val tagIds: List<String>,
    val imageKey: String?,
    val source: String,
)
