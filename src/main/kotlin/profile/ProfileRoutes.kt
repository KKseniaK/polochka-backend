package com.hse.profile

import com.hse.auth.ApiError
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
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@get
            }

            val profile = repository.getProfile(userId)
            if (profile == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.USER_NOT_FOUND))
                return@get
            }

            call.respond(profile)
        }

        put {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@put
            }

            val request = call.receive<UpdateProfileRequest>()
            val email = request.email.trim()
            val displayName = request.displayName.trim()
            if (displayName.isBlank() || !email.isValidEmail()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.CHECK_NAME_AND_EMAIL))
                return@put
            }

            when (val result = repository.updateProfile(userId, displayName, email)) {
                is UpdateProfileResult.Updated -> call.respond(result.profile)
                UpdateProfileResult.EmailChangeRequired -> {
                    call.respond(HttpStatusCode.Conflict, ErrorResponse(ApiError.EMAIL_CHANGE_REQUIRES_VERIFICATION))
                }
                UpdateProfileResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.USER_NOT_FOUND))
            }
        }
    }
}

private fun String.isValidEmail(): Boolean =
    contains("@") && substringAfter("@").contains(".") && !contains(" ")
