package com.hse.auth

import com.hse.security.PasswordHasher
import com.hse.security.TokenStorage
import com.hse.security.authenticatedUserId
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
) {
    route("/auth") {
        post("/register") {
            if (!call.allowAuthAttempt(limiter, "register-source", call.request.local.remoteHost, AuthRateLimiter.REGISTER_SOURCE)) return@post
            val request = call.receive<RegisterRequest>()
            val email = CredentialPolicy.normalizeEmail(request.email)
            val displayName = request.displayName.trim()

            if (!CredentialPolicy.isValidEmail(email) || !CredentialPolicy.isValidNewPassword(request.password) ||
                !CredentialPolicy.isValidDisplayName(displayName)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Check email and password"))
                return@post
            }
            if (!call.allowAuthAttempt(limiter, "register-email", email, AuthRateLimiter.REGISTER_EMAIL)) return@post

            when (val result = repository.createUser(email, displayName, PasswordHasher.hash(request.password))) {
                is CreateUserResult.Created -> call.respond(result.user.toAuthResponse())
                CreateUserResult.EmailAlreadyExists -> {
                    call.respond(HttpStatusCode.Conflict, ErrorResponse("User with this email already exists"))
                }
            }
        }

        post("/login") {
            if (!call.allowAuthAttempt(limiter, "login-source", call.request.local.remoteHost, AuthRateLimiter.LOGIN_SOURCE)) return@post
            val request = call.receive<LoginRequest>()
            val email = CredentialPolicy.normalizeEmail(request.email)
            if (!CredentialPolicy.isValidEmail(email) || !CredentialPolicy.isSupportedPassword(request.password)) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid email or password"))
                return@post
            }
            if (!call.allowAuthAttempt(limiter, "login-email", email, AuthRateLimiter.LOGIN_EMAIL)) return@post
            val user = repository.findUserByEmail(email)

            // A dummy BCrypt check avoids the fast path for a valid but unknown address.
            val matches = PasswordHasher.matches(request.password, user?.passwordHash ?: DUMMY_PASSWORD_HASH)
            if (user == null || !matches) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid email or password"))
                return@post
            }

            call.respond(user.toAuthResponse())
        }

        get("/me") {
            val userId = call.authenticatedUserId()
            val user = userId?.let(repository::findUserById)

            if (user == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@get
            }

            call.respond(user.toResponse())
        }

        post("/logout") {
            val token = call.request.headers[HttpHeaders.Authorization].bearerToken()
            if (token == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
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
    respond(HttpStatusCode.TooManyRequests, ErrorResponse("Too many attempts. Try again later."))
    return false
}

private val DUMMY_PASSWORD_HASH = PasswordHasher.hash("unused-dummy-password-check")

private fun UserRecord.toAuthResponse(): AuthResponse =
    AuthResponse(
        token = TokenStorage.createToken(id),
        user = toResponse(),
    )

private fun UserRecord.toResponse(): UserResponse =
    UserResponse(
        id = id.toString(),
        email = email,
        displayName = displayName,
    )
