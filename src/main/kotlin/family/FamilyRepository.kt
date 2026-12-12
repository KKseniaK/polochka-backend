package com.hse.family

import com.hse.database.FamiliesTable
import com.hse.i18n.ServiceText
import com.hse.database.InvitationsTable
import com.hse.database.MembershipsTable
import com.hse.database.UsersTable
import java.util.UUID
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

class FamilyRepository {

    fun getFamilyForUser(userId: UUID): FamilyResponse? =
        transaction {
            val active = UsersTable.selectAll().where { UsersTable.id eq userId }.forUpdate().firstOrNull()
                ?: return@transaction null
            if (active[UsersTable.deactivatedAt] != null) return@transaction null
            val memberships = MembershipsTable
                .selectAll()
                .where { MembershipsTable.userId eq userId }
                .limit(2).toList()
            if (memberships.size > 1) return@transaction null
            val membership = memberships.singleOrNull() ?: createDefaultFamily(userId)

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

    fun removeMember(currentUserId: UUID, memberId: UUID): RemoveMemberResult =
        transaction {
            UsersTable.selectAll().where { UsersTable.id inList listOf(currentUserId, memberId) }
                .orderBy(UsersTable.id).forUpdate().toList()
            val currentMembership = MembershipsTable
                .selectAll()
                .where { MembershipsTable.userId eq currentUserId }
                .limit(2).toList().singleOrNull()
                ?: return@transaction RemoveMemberResult.NotAllowed

            if (currentMembership[MembershipsTable.role] != ROLE_OWNER || currentUserId == memberId) {
                return@transaction RemoveMemberResult.NotAllowed
            }

            val familyId = currentMembership[MembershipsTable.familyId]
            val removed = MembershipsTable.deleteWhere {
                (MembershipsTable.familyId eq familyId) and (MembershipsTable.userId eq memberId)
            }
            if (removed > 0) RemoveMemberResult.Removed else RemoveMemberResult.NotFound
        }

    private fun getMembers(familyId: UUID, currentUserId: UUID): List<FamilyMemberResponse> {
        val memberships = MembershipsTable
            .selectAll()
            .where { MembershipsTable.familyId eq familyId }
            .orderBy(MembershipsTable.joinedAt to org.jetbrains.exposed.sql.SortOrder.ASC, MembershipsTable.userId to org.jetbrains.exposed.sql.SortOrder.ASC)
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
                joinedAt = membership[MembershipsTable.joinedAt].toString(),
                emailVerified = user[UsersTable.emailVerifiedAt] != null,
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
            row[name] = ServiceText.text("family.name", user[UsersTable.displayName]?.ifBlank { null } ?: ServiceText.text("family.personal"))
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

enum class RemoveMemberResult { Removed, NotAllowed, NotFound }
