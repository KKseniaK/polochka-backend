package com.hse.security

import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import java.util.UUID

fun ApplicationCall.authenticatedUserId(): UUID? {
    val token = request.headers[HttpHeaders.Authorization].bearerToken() ?: return null
    return TokenStorage.findUserId(token)
}

internal fun String?.bearerToken(): String? =
    this
        ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
        ?.substring("Bearer ".length)
        ?.trim()
        ?.takeIf { it.isNotBlank() }
