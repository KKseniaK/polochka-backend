package com.hse.security

import com.hse.database.AuthRateLimitsTable
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insertIgnore
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

data class AuthAttemptLimit(val attempts: Int, val window: Duration) {
    init {
        require(attempts > 0 && window >= Duration.ofSeconds(1))
    }
}

class AuthRateLimiter(private val clock: Clock = Clock.systemUTC()) {
    private val nextCleanup = AtomicReference(Instant.MIN)

    // The row lock serializes admissions for the same bucket across threads/processes.
    // Keys are hashed before persistence: neither email addresses nor peer IPs are stored.
    fun retryAfterSeconds(scope: String, identity: String, limit: AuthAttemptLimit): Long? {
        val now = clock.instant()
        cleanup(now)
        val key = MessageDigest.getInstance("SHA-256")
            .digest("$scope\u0000$identity".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return transaction {
            AuthRateLimitsTable.insertIgnore { row ->
                row[bucketHash] = key
                row[attempts] = 0
                row[expiresAt] = now.plus(limit.window)
            }
            val row = AuthRateLimitsTable.selectAll()
                .where { AuthRateLimitsTable.bucketHash eq key }.forUpdate().single()
            val expired = !row[AuthRateLimitsTable.expiresAt].isAfter(now)
            val attempts = if (expired) 0 else row[AuthRateLimitsTable.attempts]
            if (attempts >= limit.attempts) {
                val remaining = Duration.between(now, row[AuthRateLimitsTable.expiresAt]).toMillis()
                return@transaction ((remaining + 999) / 1000).coerceAtLeast(1)
            }
            AuthRateLimitsTable.update({ AuthRateLimitsTable.bucketHash eq key }) { update ->
                update[AuthRateLimitsTable.attempts] = attempts + 1
                if (expired) update[expiresAt] = now.plus(limit.window)
            }
            null
        }
    }

    private fun cleanup(now: Instant) {
        val next = nextCleanup.get()
        if (!now.isBefore(next) && nextCleanup.compareAndSet(next, now.plusSeconds(60))) {
            // Retain a grace interval to avoid deleting rows used by current requests.
            transaction { AuthRateLimitsTable.deleteWhere { expiresAt lessEq now.minus(Duration.ofDays(1)) } }
        }
    }

    companion object {
        val LOGIN_SOURCE = AuthAttemptLimit(60, Duration.ofMinutes(1))
        val LOGIN_EMAIL = AuthAttemptLimit(10, Duration.ofMinutes(15))
        val REGISTER_SOURCE = AuthAttemptLimit(20, Duration.ofHours(1))
        val REGISTER_EMAIL = AuthAttemptLimit(5, Duration.ofHours(1))
        val RECOVERY_SOURCE = AuthAttemptLimit(20, Duration.ofHours(1))
        val RECOVERY_EMAIL = AuthAttemptLimit(3, Duration.ofMinutes(15))
    }
}
