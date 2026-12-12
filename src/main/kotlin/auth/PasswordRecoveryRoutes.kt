package com.hse.auth

import com.hse.auth.ApiError
import com.hse.security.AuthAttemptLimit
import com.hse.security.AuthRateLimiter
import com.hse.security.PasswordHasher
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable data class PasswordRecoveryRequest(val email: String)
@Serializable data class PasswordResetRequest(val token: String, val password: String)
@Serializable data class PasswordRecoveryAccepted(val message: String)

fun Route.passwordRecoveryRoutes(service: PasswordRecoveryService, limiter: AuthRateLimiter) {
    post("/auth/password/forgot") {
        if (!call.allowAuthAttempt(limiter, "recovery-source", call.request.local.remoteHost, AuthRateLimiter.RECOVERY_SOURCE)) return@post
        val email = CredentialPolicy.normalizeEmail(call.receive<PasswordRecoveryRequest>().email)
        if (!CredentialPolicy.isValidEmail(email)) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.CHECK_EMAIL)); return@post
        }
        if (!call.allowAuthAttempt(limiter, "recovery-email", email, AuthRateLimiter.RECOVERY_EMAIL)) return@post
        if (!service.request(email)) {
            call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse(ApiError.PASSWORD_RECOVERY_IS_TEMPORARILY_UNAVAILABLE)); return@post
        }
        call.respond(HttpStatusCode.Accepted, PasswordRecoveryAccepted(ApiMessages.text("recovery_accepted")))
    }
    post("/auth/password/reset") {
        if (!call.allowAuthAttempt(limiter, "reset-source", call.request.local.remoteHost, AuthAttemptLimit(20, Duration.ofHours(1)))) return@post
        val request = call.receive<PasswordResetRequest>()
        if (!PasswordRecoveryRepository.isValidToken(request.token) || !CredentialPolicy.isValidNewPassword(request.password)) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_RESET_LINK_OR_PASSWORD)); return@post
        }
        if (!call.allowAuthAttempt(limiter, "reset-token", request.token, AuthAttemptLimit(5, Duration.ofMinutes(15)))) return@post
        val changed = withContext(Dispatchers.IO) { service.reset(request.token, PasswordHasher.hash(request.password)) }
        if (changed) call.respond(HttpStatusCode.NoContent) else call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_OR_EXPIRED_RESET_LINK))
    }
}
