package com.hse.auth

import com.hse.database.PasswordResetTokensTable
import com.hse.database.SessionsTable
import com.hse.database.UsersTable
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.Base64
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

// Not a data class: default toString must never expose a reset token.
class IssuedPasswordReset(val email: String, val token: String)

class PasswordRecoveryRepository(private val clock: Clock = Clock.systemUTC()) {
    fun issue(email: String): IssuedPasswordReset? = transaction {
        val now = clock.instant()
        val user = UsersTable.selectAll().where { UsersTable.email eq email }.forUpdate().firstOrNull()
            ?: return@transaction null
        if (user[UsersTable.deactivatedAt] != null) return@transaction null
        val userId = user[UsersTable.id]
        PasswordResetTokensTable.deleteWhere { PasswordResetTokensTable.userId eq userId }
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        PasswordResetTokensTable.insert { row ->
            row[tokenHash] = hash(token)
            row[PasswordResetTokensTable.userId] = userId
            row[createdAt] = now
            row[expiresAt] = now.plus(Duration.ofMinutes(15))
        }
        IssuedPasswordReset(email, token)
    }

    fun discard(token: String) = transaction {
        PasswordResetTokensTable.deleteWhere { tokenHash eq hash(token) }
    }

    fun consume(token: String, newPasswordHash: String): Boolean {
        if (!isValidToken(token)) return false
        return transaction {
            val tokenHash = hash(token)
            val userId = PasswordResetTokensTable.selectAll()
                .where { PasswordResetTokensTable.tokenHash eq tokenHash }
                .firstOrNull()?.get(PasswordResetTokensTable.userId) ?: return@transaction false
            // Consistent user -> reset token lock order with issue() and session issuance.
            val user = UsersTable.selectAll().where { UsersTable.id eq userId }.forUpdate().firstOrNull()
                ?: return@transaction false
            if (user[UsersTable.deactivatedAt] != null) return@transaction false
            val row = PasswordResetTokensTable.selectAll()
                .where { PasswordResetTokensTable.tokenHash eq tokenHash }.forUpdate().firstOrNull()
                ?: return@transaction false
            if (!row[PasswordResetTokensTable.expiresAt].isAfter(clock.instant())) return@transaction false
            UsersTable.update({ UsersTable.id eq userId }) {
                it[passwordHash] = newPasswordHash
                it[credentialVersion] = user[UsersTable.credentialVersion] + 1
            }
            com.hse.database.EmailVerificationTokensTable.deleteWhere { com.hse.database.EmailVerificationTokensTable.userId eq userId }
            PasswordResetTokensTable.deleteWhere { PasswordResetTokensTable.userId eq userId }
            SessionsTable.deleteWhere { SessionsTable.userId eq userId }
            true
        }
    }

    fun cleanupExpired() = transaction {
        PasswordResetTokensTable.deleteWhere { expiresAt lessEq clock.instant() }
    }

    companion object {
        fun isValidToken(token: String): Boolean = token.matches(Regex("[A-Za-z0-9_-]{43}"))
        private fun hash(token: String): String = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
