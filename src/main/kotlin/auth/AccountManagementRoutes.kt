package com.hse.auth

import com.hse.security.sessionProtected
import com.hse.family.*
import com.hse.security.*
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Route.accountManagementRoutes(limiter: AuthRateLimiter) {
    sessionProtected {
        val accounts = AccountDeactivationRepository()
        get("/auth/account/deactivation-preview") {
            val id = call.sessionUserId()
            try { call.respond(accounts.preview(id)) }
            catch (failure: OwnershipFailure) { call.respond(ownershipStatus(failure.error), ErrorResponse(failure.error)) }
        }
        post("/auth/account/deactivate") {
            val user = call.sessionUserId().let { AuthRepository().findUserById(it) }
            if (user == null) { call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN)); return@post }
            if (!call.allowAuthAttempt(limiter, "account-deactivation", user.id.toString(), AuthAttemptLimit(5, Duration.ofHours(1)))) return@post
            val request = call.receive<AccountDeactivationRequest>()
            if (request.userId != user.id.toString()) { call.respond(HttpStatusCode.Conflict, ErrorResponse(ApiError.OWNERSHIP_CHANGED_REVIEW)); return@post }
            val matches = withContext(Dispatchers.IO) { CredentialPolicy.isSupportedPassword(request.password) && PasswordHasher.matches(request.password, user.passwordHash) }
            if (!matches) { call.respond(HttpStatusCode.Forbidden, ErrorResponse(ApiError.REAUTHENTICATION_FAILED)); return@post }
            try {
                accounts.deactivate(user, request.familyId, request.successorId)
                call.respond(HttpStatusCode.NoContent)
            } catch (failure: OwnershipFailure) { call.respond(ownershipStatus(failure.error), ErrorResponse(failure.error)) }
        }
        post("/family/ownership/transfer") {
            val user = call.sessionUserId().let { AuthRepository().findUserById(it) }
            if (user == null) { call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN)); return@post }
            if (!call.allowAuthAttempt(limiter, "ownership-transfer", user.id.toString(), AuthAttemptLimit(5, Duration.ofHours(1)))) return@post
            val request = call.receive<TransferOwnershipRequest>()
            if (request.ownerId != user.id.toString()) { call.respond(HttpStatusCode.Conflict, ErrorResponse(ApiError.OWNERSHIP_CHANGED_REVIEW)); return@post }
            val familyId = runCatching { UUID.fromString(request.familyId) }.getOrNull()
            val memberId = runCatching { UUID.fromString(request.memberId) }.getOrNull()
            if (familyId == null || memberId == null) { call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_MEMBER_ID)); return@post }
            val matches = withContext(Dispatchers.IO) { CredentialPolicy.isSupportedPassword(request.password) && PasswordHasher.matches(request.password, user.passwordHash) }
            if (!matches) { call.respond(HttpStatusCode.Forbidden, ErrorResponse(ApiError.REAUTHENTICATION_FAILED)); return@post }
            try { call.respond(FamilyOwnershipRepository().transfer(user, familyId, memberId)) }
            catch (failure: OwnershipFailure) { call.respond(ownershipStatus(failure.error), ErrorResponse(failure.error)) }
        }
    }
}

private fun ownershipStatus(error: ApiError) = when (error) {
    ApiError.INVALID_TOKEN -> HttpStatusCode.Unauthorized
    ApiError.ONLY_OWNER_CAN_TRANSFER, ApiError.EMAIL_NOT_VERIFIED -> HttpStatusCode.Forbidden
    else -> HttpStatusCode.Conflict
}
