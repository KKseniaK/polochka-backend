package com.hse.onboarding

import com.hse.security.sessionProtected
import com.hse.auth.ApiError
import com.hse.auth.ErrorResponse
import com.hse.security.sessionUserId
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.route

fun Route.onboardingRoutes(repository: OnboardingRepository = OnboardingRepository()) {
    sessionProtected {
        route("/me/onboarding") {
            get {
                val userId = call.sessionUserId()

                call.respond(repository.getState(userId))
            }

            put {
                val userId = call.sessionUserId()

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
}
