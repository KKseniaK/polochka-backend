package com.hse.auth

import com.hse.database.*
import com.hse.family.*
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq

@Serializable data class AccountDeactivationPreview(
    val userId: String, val familyId: String?, val successorId: String?, val successorName: String?,
    val canDeactivate: Boolean, val archiveFamily: Boolean,
)
@Serializable class AccountDeactivationRequest(val userId: String, val password: String, val familyId: String? = null, val successorId: String? = null)

class AccountDeactivationRepository {
    fun preview(userId: UUID): AccountDeactivationPreview = lockedFamily(userId) { _, own, members -> plan(userId, own, members) }

    fun deactivate(snapshot: UserRecord, expectedFamilyId: String?, expectedSuccessorId: String?) = lockedFamily(snapshot.id) { user, own, members ->
        requireCredentialSnapshot(user, snapshot)
        val plan = plan(snapshot.id, own, members)
        if (!plan.canDeactivate) throw OwnershipFailure(ApiError.NO_ELIGIBLE_SUCCESSOR)
        if (plan.familyId != expectedFamilyId || plan.successorId != expectedSuccessorId) throw OwnershipFailure(ApiError.OWNERSHIP_CHANGED_REVIEW)
        val familyId = own?.get(MembershipsTable.familyId)
        if (familyId != null && plan.successorId != null) promoteOwner(familyId, snapshot.id, UUID.fromString(plan.successorId))
        MembershipsTable.deleteWhere { userId eq snapshot.id }
        if (familyId != null && plan.archiveFamily) {
            FamiliesTable.update({ FamiliesTable.id eq familyId }) { it[status] = "archived" }
            FamilyInviteTokensTable.deleteWhere { FamilyInviteTokensTable.familyId eq familyId }
        }
        SessionsTable.deleteWhere { userId eq snapshot.id }
        PasswordResetTokensTable.deleteWhere { userId eq snapshot.id }
        EmailVerificationTokensTable.deleteWhere { userId eq snapshot.id }
        FamilyInviteTokensTable.deleteWhere { (inviterId eq snapshot.id) or (email eq snapshot.email) }
        InvitationsTable.deleteWhere { emailInvited eq snapshot.email }
        UserPreferencesTable.deleteWhere { userId eq snapshot.id }
        UserRestrictionsTable.deleteWhere { userId eq snapshot.id }
        UserProfilesTable.deleteWhere { userId eq snapshot.id }
        UsersTable.update({ UsersTable.id eq snapshot.id }) {
            it[email] = "deleted-${UUID.randomUUID()}@polochka.invalid"
            it[displayName] = null; it[passwordHash] = ""; it[emailVerifiedAt] = null
            it[credentialVersion] = user[UsersTable.credentialVersion] + 1
            it[deactivatedAt] = Instant.now()
        }
    }

    private fun plan(userId: UUID, own: ResultRow?, members: List<ResultRow>): AccountDeactivationPreview {
        val others = members.filter { it[MembershipsTable.userId] != userId }
        val isOwner = own?.get(MembershipsTable.role) == "owner"
        val successor = if (isOwner) others.firstOrNull { eligibleOwner(it[MembershipsTable.userId]) } else null
        val nextUser = successor?.let { UsersTable.selectAll().where { UsersTable.id eq it[MembershipsTable.userId] }.single() }
        return AccountDeactivationPreview(userId.toString(), own?.get(MembershipsTable.familyId)?.toString(),
            nextUser?.get(UsersTable.id)?.toString(), nextUser?.let { it[UsersTable.displayName] ?: it[UsersTable.email] },
            !isOwner || others.isEmpty() || successor != null, own != null && others.isEmpty())
    }
}
