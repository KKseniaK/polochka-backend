package com.hse.auth

import com.hse.security.PasswordHasher
import com.hse.security.TokenStorage
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.authRoutes(repository: AuthRepository = AuthRepository()) {
    route("/auth") {
        post("/register") {
            val request = call.receive<RegisterRequest>()
            val email = request.email.cleanEmail()
            val displayName = request.displayName.trim().ifBlank { null }

            if (email.isBlank() || request.password.length < 6) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Check email and password"))
                return@post
            }

            when (val result = repository.createUser(email, displayName, PasswordHasher.hash(request.password))) {
                is CreateUserResult.Created -> call.respond(result.user.toAuthResponse())
                CreateUserResult.EmailAlreadyExists -> {
                    call.respond(HttpStatusCode.Conflict, ErrorResponse("User with this email already exists"))
                }
            }
        }

        post("/login") {
            val request = call.receive<LoginRequest>()
            val user = repository.findUserByEmail(request.email.cleanEmail())

            if (user == null || !PasswordHasher.matches(request.password, user.passwordHash)) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid email or password"))
                return@post
            }

            call.respond(user.toAuthResponse())
        }

        get("/me") {
            val token = call.request.headers[HttpHeaders.Authorization].bearerToken()
            val userId = token?.let(TokenStorage::findUserId)
            val user = userId?.let(repository::findUserById)

            if (user == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@get
            }

            call.respond(user.toResponse())
        }
    }
}

private fun String.cleanEmail(): String = trim().lowercase()

private fun String?.bearerToken(): String? =
    this
        ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
        ?.substringAfter("Bearer ")
        ?.trim()
        ?.takeIf { it.isNotBlank() }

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
