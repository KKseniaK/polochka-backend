package com.hse.auth

import com.hse.security.sessionProtected
import com.hse.security.AuthAttemptLimit
import com.hse.security.AuthRateLimiter
import com.hse.security.sessionUserId
import com.hse.security.PasswordHasher
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import java.time.Duration
import kotlinx.serialization.Serializable

@Serializable class EmailConfirmationRequest(val token: String)
@Serializable class EmailChangeRequest(val email: String, val password: String)
@Serializable data class EmailChangedResponse(val userId: String)

fun Route.emailVerificationRoutes(service: EmailVerificationService, limiter: AuthRateLimiter) {
    sessionProtected {
        post("/auth/email/change") {
            val user = call.sessionUserId().let { AuthRepository().findUserById(it) }
            if (user == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN)); return@post
            }
            if (!call.allowAuthAttempt(limiter, "email-change-user", user.id.toString(), AuthAttemptLimit(3, Duration.ofHours(1)))) return@post
            if (!call.allowAuthAttempt(limiter, "email-change-source", call.request.local.remoteHost, AuthAttemptLimit(20, Duration.ofHours(1)))) return@post
            val request = call.receive<EmailChangeRequest>()
            val target = CredentialPolicy.normalizeEmail(request.email)
            if (!CredentialPolicy.isValidEmail(target) || target == user.email) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.CHECK_EMAIL)); return@post
            }
            if (!CredentialPolicy.isSupportedPassword(request.password) || !PasswordHasher.matches(request.password, user.passwordHash)) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse(ApiError.REAUTHENTICATION_FAILED)); return@post
            }
            if (!call.allowAuthAttempt(limiter, "email-change-target", target, AuthAttemptLimit(5, Duration.ofHours(1)))) return@post
            if (AuthRepository().findUserByEmail(target) != null) {
                call.respond(HttpStatusCode.Conflict, ErrorResponse(ApiError.USER_WITH_THIS_EMAIL_ALREADY_EXISTS)); return@post
            }
            if (!service.requestChange(user, target)) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse(ApiError.EMAIL_VERIFICATION_UNAVAILABLE)); return@post
            }
            call.respond(HttpStatusCode.Accepted)
        }
    }
    post("/auth/email/change/confirm") {
        if (!call.allowAuthAttempt(limiter, "email-change-confirm-source", call.request.local.remoteHost, AuthAttemptLimit(40, Duration.ofHours(1)))) return@post
        val token = call.receive<EmailConfirmationRequest>().token
        if (!EmailVerificationRepository.isValidToken(token)) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_EMAIL_VERIFICATION_LINK)); return@post
        }
        if (!call.allowAuthAttempt(limiter, "email-change-confirm-token", token, AuthAttemptLimit(5, Duration.ofMinutes(15)))) return@post
        when (val result = service.confirmChange(token)) {
            is EmailConfirmationResult.Changed -> call.respond(EmailChangedResponse(result.userId))
            EmailConfirmationResult.AddressUnavailable -> call.respond(HttpStatusCode.Conflict, ErrorResponse(ApiError.USER_WITH_THIS_EMAIL_ALREADY_EXISTS))
            else -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_EMAIL_VERIFICATION_LINK))
        }
    }
    sessionProtected {
        post("/auth/email/verification/request") {
            val id = call.sessionUserId()
            val user = id.let { AuthRepository().findUserById(it) }
            if (user == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN)); return@post
            }
            if (!call.allowAuthAttempt(limiter, "verify-user", id.toString(), AuthAttemptLimit(3, Duration.ofMinutes(15)))) return@post
            if (!call.allowAuthAttempt(limiter, "verify-source", call.request.local.remoteHost, AuthAttemptLimit(20, Duration.ofHours(1)))) return@post
            if (!service.request(user)) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse(ApiError.EMAIL_VERIFICATION_UNAVAILABLE)); return@post
            }
            call.respond(HttpStatusCode.Accepted)
        }
    }
    post("/auth/email/confirm") {
        if (!call.allowAuthAttempt(limiter, "verify-confirm-source", call.request.local.remoteHost, AuthAttemptLimit(40, Duration.ofHours(1)))) return@post
        val token = call.receive<EmailConfirmationRequest>().token
        if (!EmailVerificationRepository.isValidToken(token)) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_EMAIL_VERIFICATION_LINK)); return@post
        }
        if (!call.allowAuthAttempt(limiter, "verify-confirm-token", token, AuthAttemptLimit(5, Duration.ofMinutes(15)))) return@post
        if (service.confirm(token)) call.respond(HttpStatusCode.NoContent)
        else call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_EMAIL_VERIFICATION_LINK))
    }
}
