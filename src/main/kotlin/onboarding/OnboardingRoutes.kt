package com.hse.onboarding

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

fun Route.onboardingRoutes(repository: OnboardingRepository = OnboardingRepository()) {
    route("/me/onboarding") {
        get {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@get
            }

            call.respond(repository.getState(userId))
        }

        put {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@put
            }

            when (val result = repository.completeOnboarding(userId, call.receive())) {
                SaveOnboardingResult.AccountUnavailable -> call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                is SaveOnboardingResult.Saved -> call.respond(result.state)
                is SaveOnboardingResult.UnknownTags -> {
                    call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse(ApiError.UNKNOWN_TAGS)
                    )
                }
            }
        }
    }
}
