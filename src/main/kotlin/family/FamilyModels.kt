package com.hse.family

import kotlinx.serialization.Serializable

@Serializable
data class FamilyResponse(
    val id: String,
    val name: String,
    val members: List<FamilyMemberResponse>,
)

@Serializable
data class FamilyMemberResponse(
    val id: String,
    val name: String,
    val email: String,
    val role: String,
    val status: String,
    val isCurrentUser: Boolean = false,
)

@Serializable
data class InviteFamilyMemberRequest(
    val email: String,
)

@Serializable
data class InviteFamilyMemberResponse(
    val inviteLink: String,
    val member: FamilyMemberResponse,
)
