package com.hse.auth

import kotlinx.serialization.Serializable

@Serializable
data class LoginRequest(
    val email: String,
    val password: String,
)

@Serializable
data class RegisterRequest(
    val email: String,
    val password: String,
    val displayName: String,
)

@Serializable
data class AuthResponse(
    val token: String,
    val user: UserResponse,
)

@Serializable
data class UserResponse(
    val id: String,
    val email: String,
    val displayName: String?,
    val emailVerified: Boolean,
)

@Serializable
data class ErrorResponse(
    val message: String,
    val code: String = "request_failed",
) {
    constructor(error: ApiError) : this(error.message, error.code)
}
