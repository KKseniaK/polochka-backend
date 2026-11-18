package com.hse.security

import java.util.UUID
import java.time.Duration

object TokenStorage {
    @Volatile
    private var repository = SessionRepository()

    fun configure(lifetimeDays: Long) {
        require(lifetimeDays in 1..365) { "Session lifetime must be between 1 and 365 days" }
        repository = SessionRepository(lifetime = Duration.ofDays(lifetimeDays))
    }

    fun createToken(userId: UUID): String = repository.createToken(userId)

    fun findUserId(token: String): UUID? = repository.findUserId(token)

    fun revokeToken(token: String) = repository.revokeToken(token)
}
