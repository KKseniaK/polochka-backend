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
    val joinedAt: String? = null,
    val emailVerified: Boolean = false,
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

@Serializable class FamilyInvitationTokenRequest(val token: String)
@Serializable class AcceptFamilyInvitationRequest(val token: String, val leaveCurrentFamily: Boolean = false)
