package com.hse.security

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object TokenStorage {
    private val userIdsByToken = ConcurrentHashMap<String, UUID>()

    // MVP storage: tokens live only until the backend process restarts.
    fun createToken(userId: UUID): String {
        val token = UUID.randomUUID().toString()
        userIdsByToken[token] = userId
        return token
    }

    fun findUserId(token: String): UUID? = userIdsByToken[token]
}
