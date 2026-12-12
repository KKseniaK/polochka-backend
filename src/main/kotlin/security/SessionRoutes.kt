package com.hse.security

import com.hse.auth.ApiError
import com.hse.auth.ErrorResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SessionPrincipal(val userId: UUID)

private class SessionProvider(config: Config) : AuthenticationProvider(config) {
    class Config : AuthenticationProvider.Config("session")
    override suspend fun onAuthenticate(context: AuthenticationContext) {
        val token = context.call.request.headers["Authorization"].bearerToken()
        val userId = token?.let { withContext(Dispatchers.IO) { TokenStorage.findUserId(it) } }
        if (userId != null) context.principal(SessionPrincipal(userId))
        else context.challenge("session", AuthenticationFailedCause.InvalidCredentials) { challenge, call ->
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
            challenge.complete()
        }
    }
}

/** All handlers registered here require a valid persistent session before reading request bodies. */
fun Route.sessionProtected(build: Route.() -> Unit) {
    if (application.pluginOrNull(Authentication) == null) {
        application.install(Authentication) {
            register(SessionProvider(SessionProvider.Config()))
        }
    }
    authenticate("session") { build() }
}
