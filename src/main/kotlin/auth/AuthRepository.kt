package com.hse.auth

import com.hse.database.FamiliesTable
import com.hse.database.MembershipsTable
import com.hse.database.UserProfilesTable
import com.hse.database.UsersTable
import com.hse.security.TokenStorage
import com.hse.i18n.ServiceText
import java.util.UUID
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

class AuthRepository {

    fun issueSessionIfPasswordUnchanged(user: UserRecord): String? = transaction {
        val current = UsersTable.selectAll().where { UsersTable.id eq user.id }.forUpdate().firstOrNull()
            ?: return@transaction null
        if (current[UsersTable.deactivatedAt] != null || current[UsersTable.passwordHash] != user.passwordHash) return@transaction null
        TokenStorage.createToken(user.id)
    }

    fun createUser(email: String, displayName: String?, passwordHash: String): CreateUserResult =
        transaction {
            val existingUser = UsersTable
                .selectAll()
                .where { UsersTable.email eq email }
                .firstOrNull()

            if (existingUser != null) {
                return@transaction CreateUserResult.EmailAlreadyExists
            }

            try {
                val userId = UUID.randomUUID()
                UsersTable.insert { row ->
                    row[id] = userId
                    row[UsersTable.email] = email
                    row[UsersTable.displayName] = displayName
                    row[UsersTable.passwordHash] = passwordHash
                }
                createDefaultFamily(userId, displayName)
                createDefaultProfile(userId)

                CreateUserResult.Created(
                    UserRecord(
                        id = userId,
                        email = email,
                        displayName = displayName,
                        passwordHash = passwordHash,
                    )
                )
            } catch (_: ExposedSQLException) {
                CreateUserResult.EmailAlreadyExists
            }
        }

    fun findUserByEmail(email: String): UserRecord? =
        transaction {
            UsersTable
                .selectAll()
                .where { (UsersTable.email eq email) and UsersTable.deactivatedAt.isNull() }
                .firstOrNull()
                ?.toUserRecord()
        }

    fun findUserById(id: UUID): UserRecord? =
        transaction {
            UsersTable
                .selectAll()
                .where { (UsersTable.id eq id) and UsersTable.deactivatedAt.isNull() }
                .firstOrNull()
                ?.toUserRecord()
        }

    private fun org.jetbrains.exposed.sql.ResultRow.toUserRecord(): UserRecord =
        UserRecord(
            id = this[UsersTable.id],
            email = this[UsersTable.email],
            displayName = this[UsersTable.displayName],
            passwordHash = this[UsersTable.passwordHash],
            emailVerified = this[UsersTable.emailVerifiedAt] != null,
            credentialVersion = this[UsersTable.credentialVersion],
        )
}

private fun createDefaultFamily(userId: UUID, displayName: String?) {
    val familyId = UUID.randomUUID()
    FamiliesTable.insert { row ->
        row[id] = familyId
        row[name] = ServiceText.text("family.name", displayName?.ifBlank { null } ?: ServiceText.text("family.personal"))
        row[status] = "active"
    }
    MembershipsTable.insert { row ->
        row[id] = UUID.randomUUID()
        row[MembershipsTable.userId] = userId
        row[MembershipsTable.familyId] = familyId
        row[role] = "owner"
    }
}

private fun createDefaultProfile(userId: UUID) {
    UserProfilesTable.insert { row ->
        row[id] = UUID.randomUUID()
        row[UserProfilesTable.userId] = userId
        row[filterMode] = "warn"
        row[completedOnboarding] = false
    }
}

data class UserRecord(
    val id: UUID,
    val email: String,
    val displayName: String?,
    val passwordHash: String,
    val emailVerified: Boolean = false,
    val credentialVersion: Long = 0,
)

sealed interface CreateUserResult {
    data class Created(val user: UserRecord) : CreateUserResult
    data object EmailAlreadyExists : CreateUserResult
}
