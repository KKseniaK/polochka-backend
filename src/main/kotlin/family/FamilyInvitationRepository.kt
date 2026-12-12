package com.hse.family

import com.hse.auth.ApiError
import com.hse.auth.EmailVerificationRepository
import com.hse.database.*
import com.hse.database.FamilyInviteTokensTable as Tokens
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.Base64
import java.util.UUID
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.transactions.transaction
import kotlinx.serialization.Serializable

class InvitationFailure(val error: ApiError) : RuntimeException(error.code)
class IssuedFamilyInvitation(val token: String, val email: String, val familyName: String)
@Serializable data class InvitationPreview(val familyName: String, val currentFamilyName: String?, val needsLeaveConfirmation: Boolean)

class FamilyInvitationRepository(private val clock: Clock = Clock.systemUTC()) {
    fun authorize(inviterId: UUID): Long = transaction {
        val user = UsersTable.selectAll().where { UsersTable.id eq inviterId }.firstOrNull()
            ?: fail(ApiError.INVALID_TOKEN)
        val membership = membership(inviterId) ?: fail(ApiError.ONLY_OWNER_CAN_INVITE_MEMBERS)
        if (membership[MembershipsTable.role] != "owner") fail(ApiError.ONLY_OWNER_CAN_INVITE_MEMBERS)
        if (user[UsersTable.deactivatedAt] != null || user[UsersTable.emailVerifiedAt] == null) fail(ApiError.EMAIL_NOT_VERIFIED)
        user[UsersTable.credentialVersion]
    }

    fun issue(inviterId: UUID, expectedVersion: Long, email: String): IssuedFamilyInvitation? = transaction {
        val user = UsersTable.selectAll().where { UsersTable.id eq inviterId }.forUpdate().firstOrNull() ?: return@transaction null
        if (user[UsersTable.credentialVersion] != expectedVersion) return@transaction null
        authorize(inviterId)
        val familyId = membership(inviterId)!![MembershipsTable.familyId]
        val family = FamiliesTable.selectAll().where { FamiliesTable.id eq familyId }.forUpdate().single()
        if (family[FamiliesTable.status] != "active") return@transaction null
        Tokens.deleteWhere { expiresAt lessEq clock.instant() }
        Tokens.deleteWhere { (Tokens.familyId eq familyId) and (Tokens.email eq email) }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
        Tokens.insert {
            it[tokenHash] = hash(token); it[Tokens.inviterId] = inviterId
            it[inviterVersion] = expectedVersion; it[Tokens.familyId] = familyId
            it[Tokens.email] = email; it[expiresAt] = clock.instant().plus(Duration.ofHours(72))
        }
        IssuedFamilyInvitation(token, email, family[FamiliesTable.name])
    }

    fun preview(userId: UUID, token: String): InvitationPreview = transaction {
        val invite = checked(userId, token)
        val old = membership(userId)
        val family = FamiliesTable.selectAll().where { FamiliesTable.id eq invite[Tokens.familyId] }.single()
        val current = old?.let { row -> FamiliesTable.selectAll().where { FamiliesTable.id eq row[MembershipsTable.familyId] }.single() }
        InvitationPreview(family[FamiliesTable.name], current?.get(FamiliesTable.name), old != null)
    }

    fun accept(userId: UUID, token: String, leaveCurrentFamily: Boolean): FamilyResponse = transaction {
        if (!EmailVerificationRepository.isValidToken(token)) fail(ApiError.INVALID_FAMILY_INVITATION)
        val candidate = Tokens.selectAll().where { Tokens.tokenHash eq hash(token) }.firstOrNull()
            ?: fail(ApiError.INVALID_FAMILY_INVITATION)
        // Same user-first lock order as removal and credential changes.
        UsersTable.selectAll().where { UsersTable.id inList listOf(userId, candidate[Tokens.inviterId]) }
            .orderBy(UsersTable.id).forUpdate().toList()
        val old = membership(userId)
        val ids = listOfNotNull(candidate[Tokens.familyId], old?.get(MembershipsTable.familyId)).distinct()
        FamiliesTable.selectAll().where { FamiliesTable.id inList ids }.orderBy(FamiliesTable.id).forUpdate().toList()
        val invite = checked(userId, token)
        if (old != null) {
            if (!leaveCurrentFamily) fail(ApiError.CONFIRM_FAMILY_SWITCH)
            val previousId = old[MembershipsTable.familyId]
            val otherMembers = MembershipsTable.selectAll().where { MembershipsTable.familyId eq previousId }.toList()
                .filter { it[MembershipsTable.userId] != userId }
            if (old[MembershipsTable.role] == "owner" && otherMembers.isNotEmpty()) fail(ApiError.FAMILY_OWNER_CANNOT_LEAVE)
            MembershipsTable.deleteWhere { MembershipsTable.id eq old[MembershipsTable.id] }
            if (otherMembers.isEmpty()) FamiliesTable.update({ FamiliesTable.id eq previousId }) { it[status] = "archived" }
        }
        MembershipsTable.insert {
            it[id] = UUID.randomUUID(); it[MembershipsTable.userId] = userId
            it[familyId] = invite[Tokens.familyId]; it[role] = "member"
        }
        Tokens.deleteWhere { tokenHash eq hash(token) }
        requireNotNull(FamilyRepository().getFamilyForUser(userId))
    }

    private fun checked(userId: UUID, token: String): ResultRow {
        if (!EmailVerificationRepository.isValidToken(token)) fail(ApiError.INVALID_FAMILY_INVITATION)
        val user = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull() ?: fail(ApiError.INVALID_TOKEN)
        if (user[UsersTable.deactivatedAt] != null || user[UsersTable.emailVerifiedAt] == null) fail(ApiError.EMAIL_NOT_VERIFIED)
        val invite = Tokens.selectAll().where { Tokens.tokenHash eq hash(token) }.firstOrNull()
            ?: fail(ApiError.INVALID_FAMILY_INVITATION)
        if (invite[Tokens.email] != user[UsersTable.email] || !invite[Tokens.expiresAt].isAfter(clock.instant())) fail(ApiError.INVALID_FAMILY_INVITATION)
        val inviter = UsersTable.selectAll().where { UsersTable.id eq invite[Tokens.inviterId] }.firstOrNull()
            ?: fail(ApiError.INVALID_FAMILY_INVITATION)
        val owner = membership(invite[Tokens.inviterId]) ?: fail(ApiError.INVALID_FAMILY_INVITATION)
        val family = FamiliesTable.selectAll().where { FamiliesTable.id eq invite[Tokens.familyId] }.firstOrNull()
            ?: fail(ApiError.INVALID_FAMILY_INVITATION)
        if (inviter[UsersTable.deactivatedAt] != null || inviter[UsersTable.emailVerifiedAt] == null || inviter[UsersTable.credentialVersion] != invite[Tokens.inviterVersion] ||
            owner[MembershipsTable.role] != "owner" || owner[MembershipsTable.familyId] != invite[Tokens.familyId] || family[FamiliesTable.status] != "active") fail(ApiError.INVALID_FAMILY_INVITATION)
        if (membership(userId)?.get(MembershipsTable.familyId) == invite[Tokens.familyId]) fail(ApiError.USER_IS_ALREADY_IN_FAMILY)
        return invite
    }

    private fun membership(userId: UUID): ResultRow? {
        val rows = MembershipsTable.selectAll().where { MembershipsTable.userId eq userId }.limit(2).toList()
        if (rows.size > 1) fail(ApiError.INVALID_FAMILY_INVITATION)
        return rows.singleOrNull()
    }
    fun discard(token: String) = transaction { Tokens.deleteWhere { tokenHash eq hash(token) } }
    private fun fail(error: ApiError): Nothing = throw InvitationFailure(error)
    private fun hash(token: String) = MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }
}
