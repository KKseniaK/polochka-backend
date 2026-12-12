package com.hse.security

import io.ktor.server.application.ApplicationCall
import java.util.UUID
import io.ktor.server.auth.principal

fun ApplicationCall.sessionUserId(): UUID =
    requireNotNull(principal<SessionPrincipal>()) { "Route must be registered inside sessionProtected" }.userId

internal fun String?.bearerToken(): String? =
    this
        ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
        ?.substring("Bearer ".length)
        ?.trim()
        ?.takeIf { it.isNotBlank() }
