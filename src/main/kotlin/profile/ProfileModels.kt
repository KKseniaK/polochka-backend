package com.hse.profile

import kotlinx.serialization.Serializable

@Serializable
data class ProfileResponse(
    val id: String,
    val email: String,
    val displayName: String?,
    val familyId: String?,
)

@Serializable
data class UpdateProfileRequest(
    val displayName: String,
    val email: String,
)
