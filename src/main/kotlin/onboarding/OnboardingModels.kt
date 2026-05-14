package com.hse.onboarding

import kotlinx.serialization.Serializable

@Serializable
data class CompleteOnboardingRequest(
    val likedTagIds: List<String>,
    val restrictedTagIds: List<String>,
    val filterMode: String = "warn",
)

@Serializable
data class OnboardingStateResponse(
    val completedOnboarding: Boolean,
    val likedTagIds: List<String>,
    val restrictedTagIds: List<String>,
    val filterMode: String = "warn",
)
