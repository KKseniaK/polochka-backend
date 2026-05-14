package com.hse.family

import com.hse.database.FamiliesTable
import com.hse.database.InvitationsTable
import com.hse.database.MembershipsTable
import com.hse.database.UsersTable
import java.util.UUID
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

class FamilyRepository {

    fun getFamilyForUser(userId: UUID): FamilyResponse? =
        transaction {
            val membership = MembershipsTable
                .selectAll()
                .where { MembershipsTable.userId eq userId }
                .firstOrNull()
                ?: createDefaultFamily(userId)

            val familyId = membership[MembershipsTable.familyId]
            val family = FamiliesTable
                .selectAll()
                .where { FamiliesTable.id eq familyId }
                .firstOrNull()
                ?: return@transaction null

            FamilyResponse(
                id = familyId.toString(),
                name = family[FamiliesTable.name],
                members = getMembers(familyId, userId),
            )
        }

    fun removeMember(currentUserId: UUID, memberId: UUID): Boolean =
        transaction {
            val currentMembership = MembershipsTable
                .selectAll()
                .where { MembershipsTable.userId eq currentUserId }
                .firstOrNull()
                ?: return@transaction false

            if (currentMembership[MembershipsTable.role] != ROLE_OWNER || currentUserId == memberId) {
                return@transaction false
            }

            val familyId = currentMembership[MembershipsTable.familyId]
            MembershipsTable.deleteWhere {
                (MembershipsTable.familyId eq familyId) and (MembershipsTable.userId eq memberId)
            } > 0
        }

    fun inviteMember(currentUserId: UUID, email: String): InviteMemberResult =
        transaction {
            val cleanEmail = email.trim().lowercase()
            val currentMembership = MembershipsTable
                .selectAll()
                .where { MembershipsTable.userId eq currentUserId }
                .firstOrNull()
                ?: createDefaultFamily(currentUserId)

            if (currentMembership[MembershipsTable.role] != ROLE_OWNER) {
                return@transaction InviteMemberResult.NotAllowed
            }

            val familyId = currentMembership[MembershipsTable.familyId]
            val existingUser = UsersTable
                .selectAll()
                .where { UsersTable.email eq cleanEmail }
                .firstOrNull()

            if (existingUser != null) {
                val existingMembership = MembershipsTable
                    .selectAll()
                    .where {
                        (MembershipsTable.familyId eq familyId) and
                            (MembershipsTable.userId eq existingUser[UsersTable.id])
                    }
                    .firstOrNull()
                if (existingMembership != null) {
                    return@transaction InviteMemberResult.AlreadyInFamily
                }
            }

            val token = UUID.randomUUID().toString()
            InvitationsTable.insert { row ->
                row[id] = UUID.randomUUID()
                row[InvitationsTable.familyId] = familyId
                row[emailInvited] = cleanEmail
                row[InvitationsTable.token] = token
                row[status] = "pending"
            }

            InviteMemberResult.Created(
                InviteFamilyMemberResponse(
                    inviteLink = "https://polochka.local/invite/$token",
                    member = FamilyMemberResponse(
                        id = "invite-$token",
                        name = cleanEmail.substringBefore("@").ifBlank { "New member" },
                        email = cleanEmail,
                        role = ROLE_MEMBER,
                        status = "invited",
                        isCurrentUser = false,
                    )
                )
            )
        }

    private fun getMembers(familyId: UUID, currentUserId: UUID): List<FamilyMemberResponse> {
        val memberships = MembershipsTable
            .selectAll()
            .where { MembershipsTable.familyId eq familyId }
            .toList()

        return memberships.mapNotNull { membership ->
            val userId = membership[MembershipsTable.userId]
            val user = UsersTable
                .selectAll()
                .where { UsersTable.id eq userId }
                .firstOrNull()
                ?: return@mapNotNull null

            FamilyMemberResponse(
                id = userId.toString(),
                name = user[UsersTable.displayName] ?: user[UsersTable.email].substringBefore("@"),
                email = user[UsersTable.email],
                role = membership[MembershipsTable.role],
                status = "active",
                isCurrentUser = userId == currentUserId,
            )
        }
    }

    private fun createDefaultFamily(userId: UUID): org.jetbrains.exposed.sql.ResultRow {
        val user = UsersTable
            .selectAll()
            .where { UsersTable.id eq userId }
            .first()
        val familyId = UUID.randomUUID()
        FamiliesTable.insert { row ->
            row[id] = familyId
            row[name] = "${user[UsersTable.displayName]?.ifBlank { null } ?: "My"} family"
            row[status] = "active"
        }
        MembershipsTable.insert { row ->
            row[id] = UUID.randomUUID()
            row[MembershipsTable.userId] = userId
            row[MembershipsTable.familyId] = familyId
            row[role] = ROLE_OWNER
        }
        return MembershipsTable
            .selectAll()
            .where { MembershipsTable.userId eq userId }
            .first()
    }

    private companion object {
        const val ROLE_OWNER = "owner"
        const val ROLE_MEMBER = "member"
    }
}

sealed interface InviteMemberResult {
    data class Created(val response: InviteFamilyMemberResponse) : InviteMemberResult
    data object NotAllowed : InviteMemberResult
    data object AlreadyInFamily : InviteMemberResult
}
