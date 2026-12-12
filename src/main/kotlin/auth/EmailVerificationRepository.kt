package com.hse.auth

import com.hse.database.EmailVerificationTokensTable as Tokens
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
import org.jetbrains.exposed.exceptions.ExposedSQLException
import com.hse.database.PasswordResetTokensTable
import com.hse.database.SessionsTable

// No generated toString: raw tokens must not be exposed by diagnostic output.
class IssuedEmailVerification(val email: String, val token: String)

class EmailVerificationRepository(private val clock: Clock = Clock.systemUTC()) {
    fun issue(snapshot: UserRecord, targetEmail: String? = null): IssuedEmailVerification? = transaction {
        val user = UsersTable.selectAll().where { UsersTable.id eq snapshot.id }.forUpdate().firstOrNull()
            ?: return@transaction null
        if (user[UsersTable.deactivatedAt] != null || user[UsersTable.email] != snapshot.email ||
            user[UsersTable.credentialVersion] != snapshot.credentialVersion ||
            (targetEmail == null && user[UsersTable.emailVerifiedAt] != null)) return@transaction null
        if (targetEmail != null && (targetEmail == snapshot.email || !CredentialPolicy.isValidEmail(targetEmail) ||
            UsersTable.selectAll().where { UsersTable.email eq targetEmail }.firstOrNull() != null)) return@transaction null
        Tokens.deleteWhere { userId eq snapshot.id }
        val token = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
        val now = clock.instant()
        Tokens.insert {
            it[tokenHash] = hash(token)
            it[userId] = snapshot.id
            it[email] = snapshot.email
            it[Tokens.targetEmail] = targetEmail
            it[credentialVersion] = snapshot.credentialVersion
            it[createdAt] = now
            it[expiresAt] = now.plus(Duration.ofHours(1))
        }
        IssuedEmailVerification(targetEmail ?: snapshot.email, token)
    }

    fun consume(token: String): Boolean = consumeResult(token, changingEmail = false) == EmailConfirmationResult.Verified

    fun consumeResult(token: String, changingEmail: Boolean): EmailConfirmationResult {
        if (!isValidToken(token)) return EmailConfirmationResult.Invalid
        return try { transaction {
            val digest = hash(token)
            val userId = Tokens.selectAll().where { Tokens.tokenHash eq digest }.firstOrNull()
                ?.get(Tokens.userId) ?: return@transaction EmailConfirmationResult.Invalid
            // All credential operations lock the user first, then purpose-specific tokens.
            val user = UsersTable.selectAll().where { UsersTable.id eq userId }.forUpdate().firstOrNull()
                ?: return@transaction EmailConfirmationResult.Invalid
            val issued = Tokens.selectAll().where { Tokens.tokenHash eq digest }.forUpdate().firstOrNull()
                ?: return@transaction EmailConfirmationResult.Invalid
            val target = issued[Tokens.targetEmail]
            if (user[UsersTable.deactivatedAt] != null || !issued[Tokens.expiresAt].isAfter(clock.instant()) ||
                issued[Tokens.email] != user[UsersTable.email] ||
                issued[Tokens.credentialVersion] != user[UsersTable.credentialVersion] ||
                (target != null) != changingEmail ||
                (target == null && user[UsersTable.emailVerifiedAt] != null)) return@transaction EmailConfirmationResult.Invalid
            if (target != null && UsersTable.selectAll().where { UsersTable.email eq target }.firstOrNull() != null)
                return@transaction EmailConfirmationResult.AddressUnavailable
            UsersTable.update({ UsersTable.id eq userId }) {
                it[emailVerifiedAt] = clock.instant()
                if (target != null) {
                    it[email] = target
                    it[credentialVersion] = user[UsersTable.credentialVersion] + 1
                }
            }
            if (target != null) {
                PasswordResetTokensTable.deleteWhere { PasswordResetTokensTable.userId eq userId }
                SessionsTable.deleteWhere { SessionsTable.userId eq userId }
            }
            Tokens.deleteWhere { Tokens.userId eq userId }
            if (target == null) EmailConfirmationResult.Verified
            else EmailConfirmationResult.Changed(userId.toString(), user[UsersTable.email])
        } } catch (error: ExposedSQLException) {
            if (error.sqlState == "23505") EmailConfirmationResult.AddressUnavailable else throw error
        }
    }

    fun discard(token: String) = transaction { Tokens.deleteWhere { tokenHash eq hash(token) } }
    fun cleanupExpired() = transaction { Tokens.deleteWhere { expiresAt lessEq clock.instant() } }

    companion object {
        fun isValidToken(token: String) = token.matches(Regex("[A-Za-z0-9_-]{43}"))
        private fun hash(token: String) = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

sealed interface EmailConfirmationResult {
    data object Verified : EmailConfirmationResult
    class Changed(val userId: String, val oldEmail: String) : EmailConfirmationResult
    data object Invalid : EmailConfirmationResult
    data object AddressUnavailable : EmailConfirmationResult
}
