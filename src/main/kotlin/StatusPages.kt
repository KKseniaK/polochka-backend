package com.hse

import com.hse.auth.ApiError
import com.hse.auth.ErrorResponse
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.response.*
import io.ktor.server.plugins.BadRequestException
import kotlinx.coroutines.CancellationException

fun Application.configureStatusPages() {
    install(StatusPages) {
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_REQUEST))
        }
        exception<Throwable> { call, cause ->
            if (cause is CancellationException) throw cause
            call.application.log.error("Unhandled request failure", cause)
            call.respond(
                status = HttpStatusCode.InternalServerError,
                message = ErrorResponse(ApiError.INTERNAL_SERVER_ERROR)
            )
        }
    }
}
