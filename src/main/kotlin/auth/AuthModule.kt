package com.hse.auth

import com.hse.security.AuthRateLimiter
import io.ktor.server.application.Application
import io.ktor.server.routing.routing

/** Owns authentication routes, shared admission limits and recovery lifecycle. */
fun Application.configureAuth() {
    val limiter = AuthRateLimiter()
    val recovery = configurePasswordRecovery()
    val verification = configureEmailVerification()
    routing {
        authRoutes(limiter = limiter, verification = verification)
        accountManagementRoutes(limiter)
        passwordRecoveryRoutes(recovery, limiter)
        emailVerificationRoutes(verification, limiter)
    }
}
