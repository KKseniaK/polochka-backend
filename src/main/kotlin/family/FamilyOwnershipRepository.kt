package com.hse.family

import com.hse.auth.ApiError
import com.hse.auth.UserRecord
import com.hse.database.*
import java.util.UUID
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction

class OwnershipFailure(val error: ApiError) : RuntimeException(error.code)
internal class RetryFamilyScope : RuntimeException()

/** All user locks precede family locks, in the same order as invitation acceptance. */
internal fun <T> lockedFamily(userId: UUID, block: (ResultRow, ResultRow?, List<ResultRow>) -> T): T {
    repeat(3) {
        try {
            return transaction {
                val before = userMembership(userId)
                val familyId = before?.get(MembershipsTable.familyId)
                val ids = (if (familyId == null) emptyList() else MembershipsTable.selectAll()
                    .where { MembershipsTable.familyId eq familyId }.map { it[MembershipsTable.userId] }) + userId
                UsersTable.selectAll().where { UsersTable.id inList ids.distinct() }.orderBy(UsersTable.id).forUpdate().toList()
                val user = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull()
                    ?: throw OwnershipFailure(ApiError.INVALID_TOKEN)
                if (user[UsersTable.deactivatedAt] != null) throw OwnershipFailure(ApiError.INVALID_TOKEN)
                val current = userMembership(userId)
                if (current?.get(MembershipsTable.familyId) != familyId) throw OwnershipFailure(ApiError.OWNERSHIP_CHANGED_REVIEW)
                if (familyId != null) FamiliesTable.selectAll().where { FamiliesTable.id eq familyId }.forUpdate().single()
                val members = if (familyId == null) emptyList() else MembershipsTable.selectAll()
                    .where { MembershipsTable.familyId eq familyId }
                    .orderBy(MembershipsTable.joinedAt to SortOrder.ASC, MembershipsTable.userId to SortOrder.ASC).toList()
                if (members.any { it[MembershipsTable.userId] !in ids }) throw RetryFamilyScope()
                block(user, current, members)
            }
        } catch (_: RetryFamilyScope) { /* Reacquire a stable set in a fresh transaction. */ }
    }
    throw OwnershipFailure(ApiError.OWNERSHIP_CHANGED_REVIEW)
}

internal fun userMembership(userId: UUID): ResultRow? {
    val rows = MembershipsTable.selectAll().where { MembershipsTable.userId eq userId }.limit(2).toList()
    if (rows.size > 1) throw OwnershipFailure(ApiError.OWNERSHIP_CHANGED_REVIEW)
    return rows.singleOrNull()
}

internal fun eligibleOwner(userId: UUID): Boolean = UsersTable.selectAll().where { UsersTable.id eq userId }.singleOrNull()?.let {
    it[UsersTable.deactivatedAt] == null && it[UsersTable.emailVerifiedAt] != null && userMembership(userId) != null
} == true

internal fun requireCredentialSnapshot(user: ResultRow, snapshot: UserRecord) {
    if (user[UsersTable.passwordHash] != snapshot.passwordHash || user[UsersTable.credentialVersion] != snapshot.credentialVersion)
        throw OwnershipFailure(ApiError.OWNERSHIP_CHANGED_REVIEW)
}

internal fun promoteOwner(familyId: UUID, previousId: UUID, nextId: UUID) {
    MembershipsTable.update({ (MembershipsTable.familyId eq familyId) and (MembershipsTable.userId eq previousId) }) { it[role] = "member" }
    MembershipsTable.update({ (MembershipsTable.familyId eq familyId) and (MembershipsTable.userId eq nextId) }) { it[role] = "owner" }
    FamilyInviteTokensTable.deleteWhere { FamilyInviteTokensTable.familyId eq familyId }
    InvitationsTable.update({ (InvitationsTable.familyId eq familyId) and (InvitationsTable.status eq "pending") }) { it[status] = "cancelled" }
}

class FamilyOwnershipRepository {
    fun transfer(snapshot: UserRecord, familyId: UUID, targetId: UUID): FamilyResponse = lockedFamily(snapshot.id) { user, own, members ->
        requireCredentialSnapshot(user, snapshot)
        if (own == null || own[MembershipsTable.role] != "owner") throw OwnershipFailure(ApiError.ONLY_OWNER_CAN_TRANSFER)
        if (own[MembershipsTable.familyId] != familyId) throw OwnershipFailure(ApiError.OWNERSHIP_CHANGED_REVIEW)
        if (user[UsersTable.emailVerifiedAt] == null) throw OwnershipFailure(ApiError.EMAIL_NOT_VERIFIED)
        if (targetId == snapshot.id || members.none { it[MembershipsTable.userId] == targetId } || !eligibleOwner(targetId))
            throw OwnershipFailure(ApiError.OWNER_TARGET_INELIGIBLE)
        promoteOwner(familyId, snapshot.id, targetId)
        requireNotNull(FamilyRepository().getFamilyForUser(snapshot.id))
    }
}

@Serializable class TransferOwnershipRequest(val ownerId: String, val familyId: String, val memberId: String, val password: String)
