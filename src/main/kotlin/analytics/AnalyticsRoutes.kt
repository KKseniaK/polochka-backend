package com.hse.analytics

import com.hse.security.sessionProtected
import com.hse.auth.ApiError
import com.hse.auth.ErrorResponse
import com.hse.security.sessionUserId
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import java.time.YearMonth

fun Route.analyticsRoutes(repository: AnalyticsRepository = AnalyticsRepository()) {
    sessionProtected {
        route("/analytics") {
            get("/summary") {
                val userId = call.sessionUserId()

                val month = call.request.queryParameters["month"]
                    ?.takeIf { runCatching { YearMonth.parse(it) }.isSuccess }
                    ?: YearMonth.now().toString()

                val summary = repository.getSummary(userId, month)
                if (summary == null) {
                    call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.FAMILY_NOT_FOUND))
                } else {
                    call.respond(summary)
                }
            }
        }
    }
}
