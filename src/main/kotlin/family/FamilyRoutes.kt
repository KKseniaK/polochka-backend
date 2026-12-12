package com.hse.family

import com.hse.auth.allowAuthAttempt
import com.hse.auth.ApiError
import com.hse.auth.ErrorResponse
import com.hse.auth.CredentialPolicy
import com.hse.security.authenticatedUserId
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.util.UUID

fun Route.familyRoutes(repository: FamilyRepository = FamilyRepository(), mail: FamilyInvitationService? = null) {
    val invitations = FamilyInvitationRepository()
    val limiter = com.hse.security.AuthRateLimiter()
    post("/family/invitations/preview") {
        val userId = call.authenticatedUserId() ?: run {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN)); return@post
        }
        if (!call.allowAuthAttempt(limiter, "family-preview-user", userId.toString(), com.hse.security.AuthAttemptLimit(30, java.time.Duration.ofHours(1)))) return@post
        val request = call.receive<FamilyInvitationTokenRequest>()
        try { call.respond(invitations.preview(userId, request.token)) }
        catch (failure: InvitationFailure) { call.respond(invitationStatus(failure.error), ErrorResponse(failure.error)) }
    }
    post("/family/invitations/accept") {
        val userId = call.authenticatedUserId() ?: run {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN)); return@post
        }
        if (!call.allowAuthAttempt(limiter, "family-accept-user", userId.toString(), com.hse.security.AuthAttemptLimit(20, java.time.Duration.ofHours(1)))) return@post
        val request = call.receive<AcceptFamilyInvitationRequest>()
        try { call.respond(invitations.accept(userId, request.token, request.leaveCurrentFamily)) }
        catch (failure: InvitationFailure) { call.respond(invitationStatus(failure.error), ErrorResponse(failure.error)) }
    }
    route("/family") {
        get {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@get
            }

            val family = repository.getFamilyForUser(userId)
            if (family == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.FAMILY_NOT_FOUND))
                return@get
            }

            call.respond(family)
        }

        delete("/members/{memberId}") {
            val userId = call.authenticatedUserId()
            val memberId = call.parameters["memberId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@delete
            }

            if (memberId == null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_MEMBER_ID))
                return@delete
            }
            when (repository.removeMember(userId, memberId)) {
                RemoveMemberResult.Removed -> call.respond(HttpStatusCode.NoContent)
                RemoveMemberResult.NotAllowed -> call.respond(HttpStatusCode.Forbidden, ErrorResponse(ApiError.CANNOT_REMOVE_MEMBER))
                RemoveMemberResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.MEMBER_NOT_FOUND))
            }
        }

        post("/invitations") {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@post
            }

            val request = call.receive<InviteFamilyMemberRequest>()
            val email = CredentialPolicy.normalizeEmail(request.email)
            if (!CredentialPolicy.isValidEmail(email)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.CHECK_EMAIL))
                return@post
            }

            val version = try { invitations.authorize(userId) } catch (failure: InvitationFailure) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse(failure.error)); return@post
            }
            if (!call.allowAuthAttempt(limiter, "family-invite-user", userId.toString(), com.hse.security.AuthAttemptLimit(10, java.time.Duration.ofHours(1)))) return@post
            if (!call.allowAuthAttempt(limiter, "family-invite-email", email, com.hse.security.AuthAttemptLimit(3, java.time.Duration.ofHours(24)))) return@post
            if (mail?.request(userId, version, email) != true) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse(ApiError.FAMILY_INVITATION_UNAVAILABLE)); return@post
            }
            call.respond(HttpStatusCode.Accepted, InviteFamilyMemberResponse("", FamilyMemberResponse(
                id = "queued", name = email.substringBefore("@"), email = email,
                role = "member", status = "invited")))
        }
    }
}

private fun invitationStatus(error: ApiError) = when (error) {
    ApiError.EMAIL_NOT_VERIFIED -> HttpStatusCode.Forbidden
    ApiError.CONFIRM_FAMILY_SWITCH, ApiError.FAMILY_OWNER_CANNOT_LEAVE, ApiError.USER_IS_ALREADY_IN_FAMILY -> HttpStatusCode.Conflict
    else -> HttpStatusCode.Gone
}
