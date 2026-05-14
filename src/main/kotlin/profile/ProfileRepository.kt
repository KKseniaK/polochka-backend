package com.hse.profile

import com.hse.database.MembershipsTable
import com.hse.database.UsersTable
import java.util.UUID
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

class ProfileRepository {

    fun getProfile(userId: UUID): ProfileResponse? =
        transaction {
            val user = UsersTable
                .selectAll()
                .where { UsersTable.id eq userId }
                .firstOrNull()
                ?: return@transaction null

            ProfileResponse(
                id = user[UsersTable.id].toString(),
                email = user[UsersTable.email],
                displayName = user[UsersTable.displayName],
                familyId = findFamilyId(userId)?.toString(),
            )
        }

    fun updateProfile(userId: UUID, displayName: String, email: String): UpdateProfileResult =
        transaction {
            val cleanDisplayName = displayName.trim().ifBlank { null }
            val cleanEmail = email.trim().lowercase()

            try {
                val updatedRows = UsersTable.update({ UsersTable.id eq userId }) { row ->
                    row[UsersTable.displayName] = cleanDisplayName
                    row[UsersTable.email] = cleanEmail
                }

                if (updatedRows == 0) {
                    UpdateProfileResult.NotFound
                } else {
                    UpdateProfileResult.Updated(requireNotNull(getProfile(userId)))
                }
            } catch (_: ExposedSQLException) {
                UpdateProfileResult.EmailAlreadyExists
            }
        }

    private fun findFamilyId(userId: UUID): UUID? =
        MembershipsTable
            .selectAll()
            .where { MembershipsTable.userId eq userId }
            .firstOrNull()
            ?.get(MembershipsTable.familyId)
}

sealed interface UpdateProfileResult {
    data class Updated(val profile: ProfileResponse) : UpdateProfileResult
    data object EmailAlreadyExists : UpdateProfileResult
    data object NotFound : UpdateProfileResult
}
