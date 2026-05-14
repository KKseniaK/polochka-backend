package com.hse.profile

import com.hse.auth.ErrorResponse
import com.hse.security.authenticatedUserId
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.route

fun Route.profileRoutes(repository: ProfileRepository = ProfileRepository()) {
    route("/me/profile") {
        get {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@get
            }

            val profile = repository.getProfile(userId)
            if (profile == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("User not found"))
                return@get
            }

            call.respond(profile)
        }

        put {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@put
            }

            val request = call.receive<UpdateProfileRequest>()
            val email = request.email.trim()
            val displayName = request.displayName.trim()
            if (displayName.isBlank() || !email.isValidEmail()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Check name and email"))
                return@put
            }

            when (val result = repository.updateProfile(userId, displayName, email)) {
                is UpdateProfileResult.Updated -> call.respond(result.profile)
                UpdateProfileResult.EmailAlreadyExists -> {
                    call.respond(HttpStatusCode.Conflict, ErrorResponse("User with this email already exists"))
                }
                UpdateProfileResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorResponse("User not found"))
            }
        }
    }
}

private fun String.isValidEmail(): Boolean =
    contains("@") && substringAfter("@").contains(".") && !contains(" ")
