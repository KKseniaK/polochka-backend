package com.hse.auth

import com.hse.security.sessionProtected
import com.hse.auth.ApiError
import com.hse.security.PasswordHasher
import com.hse.security.TokenStorage
import com.hse.security.sessionUserId
import com.hse.security.bearerToken
import com.hse.security.AuthAttemptLimit
import com.hse.security.AuthRateLimiter
import io.ktor.server.application.ApplicationCall
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.authRoutes(
    repository: AuthRepository = AuthRepository(),
    limiter: AuthRateLimiter = AuthRateLimiter(),
    verification: EmailVerificationService? = null,
) {
    route("/auth") {
        post("/register") {
            if (!call.allowAuthAttempt(limiter, "register-source", call.request.local.remoteHost, AuthRateLimiter.REGISTER_SOURCE)) return@post
            val request = call.receive<RegisterRequest>()
            val email = CredentialPolicy.normalizeEmail(request.email)
            val displayName = request.displayName.trim()

            if (!CredentialPolicy.isValidEmail(email) || !CredentialPolicy.isValidNewPassword(request.password) ||
                !CredentialPolicy.isValidDisplayName(displayName)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.CHECK_EMAIL_AND_PASSWORD))
                return@post
            }
            if (!call.allowAuthAttempt(limiter, "register-email", email, AuthRateLimiter.REGISTER_EMAIL)) return@post

            when (val result = repository.createUser(email, displayName, PasswordHasher.hash(request.password))) {
                is CreateUserResult.Created -> {
                    val response = result.user.toAuthResponse(repository)
                    if (response == null) call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.CREDENTIALS_CHANGED_SIGN_IN_AGAIN))
                    else {
                        verification?.request(result.user)
                        call.respond(response)
                    }
                }
                CreateUserResult.EmailAlreadyExists -> {
                    call.respond(HttpStatusCode.Conflict, ErrorResponse(ApiError.USER_WITH_THIS_EMAIL_ALREADY_EXISTS))
                }
            }
        }

        post("/login") {
            if (!call.allowAuthAttempt(limiter, "login-source", call.request.local.remoteHost, AuthRateLimiter.LOGIN_SOURCE)) return@post
            val request = call.receive<LoginRequest>()
            val email = CredentialPolicy.normalizeEmail(request.email)
            if (!CredentialPolicy.isValidEmail(email) || !CredentialPolicy.isSupportedPassword(request.password)) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_EMAIL_OR_PASSWORD))
                return@post
            }
            if (!call.allowAuthAttempt(limiter, "login-email", email, AuthRateLimiter.LOGIN_EMAIL)) return@post
            val user = repository.findUserByEmail(email)

            // A dummy BCrypt check avoids the fast path for a valid but unknown address.
            val matches = PasswordHasher.matches(request.password, user?.passwordHash ?: DUMMY_PASSWORD_HASH)
            if (user == null || !matches) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_EMAIL_OR_PASSWORD))
                return@post
            }

            val response = user.toAuthResponse(repository)
            if (response == null) call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_EMAIL_OR_PASSWORD))
            else call.respond(response)
        }

        sessionProtected {
            get("/me") {
                val userId = call.sessionUserId()
                val user = userId.let(repository::findUserById)

                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                    return@get
                }

                call.respond(user.toResponse())
            }
        }

        post("/logout") {
            val token = call.request.headers[HttpHeaders.Authorization].bearerToken()
            if (token == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@post
            }
            TokenStorage.revokeToken(token)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

internal suspend fun ApplicationCall.allowAuthAttempt(
    limiter: AuthRateLimiter,
    scope: String,
    identity: String,
    limit: AuthAttemptLimit,
): Boolean {
    val retry = limiter.retryAfterSeconds(scope, identity, limit) ?: return true
    response.headers.append(HttpHeaders.RetryAfter, retry.toString())
    respond(HttpStatusCode.TooManyRequests, ErrorResponse(ApiError.TOO_MANY_ATTEMPTS_TRY_AGAIN_LATER))
    return false
}

private val DUMMY_PASSWORD_HASH = PasswordHasher.hash("unused-dummy-password-check")

private fun UserRecord.toAuthResponse(repository: AuthRepository): AuthResponse? {
    val token = repository.issueSessionIfPasswordUnchanged(this) ?: return null
    return AuthResponse(
        token = token,
        user = toResponse(),
    )
}

private fun UserRecord.toResponse(): UserResponse =
    UserResponse(
        id = id.toString(),
        email = email,
        displayName = displayName,
        emailVerified = emailVerified,
    )
