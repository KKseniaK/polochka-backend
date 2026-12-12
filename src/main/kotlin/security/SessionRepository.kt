package com.hse.security

import com.hse.database.SessionsTable
import com.hse.database.UsersTable
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.Base64
import java.util.UUID
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

class SessionRepository(
    private val clock: Clock = Clock.systemUTC(),
    private val lifetime: Duration = Duration.ofDays(30),
) {
    init {
        require(!lifetime.isNegative && !lifetime.isZero) { "Session lifetime must be positive" }
    }

    fun createToken(userId: UUID): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val now = clock.instant()
        transaction {
            val user = UsersTable.selectAll().where { UsersTable.id eq userId }.forUpdate().firstOrNull()
            require(user != null && user[UsersTable.deactivatedAt] == null) { "Account is not active" }
            SessionsTable.insert { row ->
                row[tokenHash] = hashToken(token)
                row[SessionsTable.userId] = userId
                row[createdAt] = now
                row[expiresAt] = now.plus(lifetime)
            }
        }
        return token
    }

    fun findUserId(token: String): UUID? {
        // New tokens are 32 random bytes encoded as unpadded base64url.
        if (!TOKEN_FORMAT.matches(token)) return null
        return transaction {
            val id = SessionsTable.selectAll()
                .where { (SessionsTable.tokenHash eq hashToken(token)) and (SessionsTable.expiresAt greater clock.instant()) }
                .firstOrNull()?.get(SessionsTable.userId) ?: return@transaction null
            UsersTable.selectAll().where { (UsersTable.id eq id) and UsersTable.deactivatedAt.isNull() }
                .firstOrNull()?.get(UsersTable.id)
        }
    }

    fun revokeToken(token: String) {
        if (!TOKEN_FORMAT.matches(token)) return
        transaction {
            SessionsTable.deleteWhere { tokenHash eq hashToken(token) }
        }
    }

    private fun hashToken(token: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        val TOKEN_FORMAT = Regex("[A-Za-z0-9_-]{43}")
    }
}
