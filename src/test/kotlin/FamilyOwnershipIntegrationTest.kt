package com.hse

import com.hse.auth.*
import com.hse.database.*
import com.hse.family.*
import com.hse.security.*
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.*
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.*

class FamilyOwnershipIntegrationTest {
    @Test fun `manual transfer requires owner password and updates permissions immediately`() = testApplication {
        server(); startApplication()
        val owner = user(); val next = user(); val familyId = join(owner, next)
        val session = SessionRepository().createToken(owner.id)
        val targetSession = SessionRepository().createToken(next.id)
        assertEquals(HttpStatusCode.Forbidden, transfer(session, owner.id, familyId, next.id, "wrong").status)
        assertNotNull(SessionRepository().findUserId(session))
        assertEquals(HttpStatusCode.Forbidden, transfer(targetSession, next.id, familyId, owner.id).status)
        assertEquals(HttpStatusCode.OK, transfer(session, owner.id, familyId, next.id).status)
        assertOwners(familyId, next.id)
        assertEquals("member", role(owner.id)); assertEquals("owner", role(next.id))
        assertEquals(HttpStatusCode.Forbidden, transfer(session, owner.id, familyId, next.id).status)
        assertEquals(RemoveMemberResult.NotAllowed, FamilyRepository().removeMember(owner.id, next.id))
        assertNotNull(SessionRepository().findUserId(session)); assertNotNull(SessionRepository().findUserId(targetSession))
    }

    @Test fun `foreign self unverified and stale account targets cannot receive ownership`() = testApplication {
        server(); startApplication()
        val owner = user(); val member = user(verified = false); val foreign = user()
        val familyId = join(owner, member)
        val repository = FamilyOwnershipRepository()
        for (id in listOf(owner.id, member.id, foreign.id)) {
            assertEquals(ApiError.OWNER_TARGET_INELIGIBLE, assertFailsWith<OwnershipFailure> { repository.transfer(owner, familyId, id) }.error)
        }
        val session = SessionRepository().createToken(owner.id)
        assertEquals(HttpStatusCode.Conflict, transfer(session, foreign.id, familyId, member.id).status)
        assertOwners(familyId, owner.id)
    }

    @Test fun `automatic succession uses joining time and skips unverified members`() = testApplication {
        server(); startApplication()
        val owner = user(); val later = user(); val earlier = user(); val unverified = user(false)
        val familyId = join(owner, later, "2022-01-01T00:00:00Z")
        join(owner, earlier, "2021-01-01T00:00:00Z")
        join(owner, unverified, "2020-01-01T00:00:00Z")
        val repository = AccountDeactivationRepository()
        val preview = repository.preview(owner.id)
        assertEquals(earlier.id.toString(), preview.successorId)
        val firstSession = SessionRepository().createToken(owner.id)
        val secondSession = SessionRepository().createToken(owner.id)
        val reset = PasswordRecoveryRepository().issue(owner.email)!!
        val verify = EmailVerificationRepository().issue(owner, "pending-${UUID.randomUUID()}@example.com")!!
        val item = com.hse.shopping.ShoppingRepository().addItem(owner.id, com.hse.shopping.CreateShoppingItemRequest("shared food"))!!
        repository.deactivate(owner, preview.familyId, preview.successorId)
        assertOwners(familyId, earlier.id)
        assertNull(AuthRepository().findUserById(owner.id)); assertNull(AuthRepository().findUserByEmail(owner.email))
        assertNull(SessionRepository().findUserId(firstSession)); assertNull(SessionRepository().findUserId(secondSession))
        assertNull(AuthRepository().issueSessionIfPasswordUnchanged(owner))
        assertNull(PasswordRecoveryRepository().issue(owner.email))
        assertFalse(PasswordRecoveryRepository().consume(reset.token, PasswordHasher.hash("a different long password")))
        assertEquals(EmailConfirmationResult.Invalid, EmailVerificationRepository().consumeResult(verify.token, true))
        assertNull(EmailVerificationRepository().issue(owner))
        assertFailsWith<IllegalArgumentException> { SessionRepository().createToken(owner.id) }
        assertNull(FamilyRepository().getFamilyForUser(owner.id))
        val shared = com.hse.shopping.ShoppingRepository().getItems(earlier.id).single { it.id == item.id }
        assertEquals("Удалённый пользователь", shared.createdByUserName)
        transaction {
            val disabled = UsersTable.selectAll().where { UsersTable.id eq owner.id }.single()
            assertNotNull(disabled[UsersTable.deactivatedAt]); assertNull(disabled[UsersTable.displayName])
            assertNotEquals(owner.email, disabled[UsersTable.email]); assertEquals("", disabled[UsersTable.passwordHash])
            assertFalse(UserProfilesTable.selectAll().where { UserProfilesTable.userId eq owner.id }.any())
        }
    }

    @Test fun `last account archives family and cannot recreate personal preferences`() = testApplication {
        server(); startApplication()
        val user = user()
        val familyId = familyId(user)
        val repository = AccountDeactivationRepository()
        val preview = repository.preview(user.id)
        assertTrue(preview.archiveFamily); assertNull(preview.successorId)
        val session = SessionRepository().createToken(user.id)
        assertEquals(HttpStatusCode.NoContent, deactivate(session, user.id, preview).status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/auth/me") { bearerAuth(session) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/auth/login") { json("""{"email":"${user.email}","password":"a long test password"}""") }.status)
        assertEquals(com.hse.onboarding.SaveOnboardingResult.AccountUnavailable,
            com.hse.onboarding.OnboardingRepository().completeOnboarding(user.id, com.hse.onboarding.CompleteOnboardingRequest(emptyList(), emptyList())))
        transaction { assertEquals("archived", FamiliesTable.selectAll().where { FamiliesTable.id eq familyId }.single()[FamiliesTable.status]) }
    }

    @Test fun `owner without an eligible successor is blocked without partial changes`() = testApplication {
        server(); startApplication()
        val owner = user(); val unverified = user(false); val id = join(owner, unverified)
        val repository = AccountDeactivationRepository()
        val preview = repository.preview(owner.id)
        assertFalse(preview.canDeactivate)
        assertEquals(ApiError.NO_ELIGIBLE_SUCCESSOR, assertFailsWith<OwnershipFailure> { repository.deactivate(owner, preview.familyId, null) }.error)
        assertNotNull(AuthRepository().findUserById(owner.id)); assertOwners(id, owner.id)
    }

    @Test fun `changed succession preview must be reviewed again`() = testApplication {
        server(); startApplication()
        val owner = user(); val first = user(); val second = user()
        val id = join(owner, first, "2020-01-01T00:00:00Z"); join(owner, second, "2021-01-01T00:00:00Z")
        val repository = AccountDeactivationRepository()
        val before = repository.preview(owner.id)
        assertEquals(RemoveMemberResult.Removed, FamilyRepository().removeMember(owner.id, first.id))
        assertEquals(ApiError.OWNERSHIP_CHANGED_REVIEW, assertFailsWith<OwnershipFailure> { repository.deactivate(owner, before.familyId, before.successorId) }.error)
        assertOwners(id, owner.id); assertNotNull(AuthRepository().findUserById(owner.id))
        assertEquals(second.id.toString(), repository.preview(owner.id).successorId)
    }

    @Test fun `ordinary member deactivation preserves owner and shared family`() = testApplication {
        server(); startApplication()
        val owner = user(); val member = user(); val id = join(owner, member)
        val r = AccountDeactivationRepository(); val preview = r.preview(member.id)
        assertNull(preview.successorId); assertFalse(preview.archiveFamily)
        r.deactivate(member, preview.familyId, preview.successorId)
        assertOwners(id, owner.id); assertNull(AuthRepository().findUserById(member.id))
        assertNotNull(AuthRepository().findUserById(owner.id))
    }

    @Test fun `stale password snapshot and wrong account preview never deactivate a different account`() = testApplication {
        server(); startApplication()
        val owner = user(); val other = user()
        val r = AccountDeactivationRepository(); val preview = r.preview(owner.id)
        val session = SessionRepository().createToken(other.id)
        assertEquals(HttpStatusCode.Conflict, deactivate(session, owner.id, preview).status)
        val reset = PasswordRecoveryRepository()
        assertTrue(reset.consume(reset.issue(owner.email)!!.token, PasswordHasher.hash("a different long password")))
        assertEquals(ApiError.OWNERSHIP_CHANGED_REVIEW, assertFailsWith<OwnershipFailure> { r.deactivate(owner, preview.familyId, preview.successorId) }.error)
        assertNotNull(AuthRepository().findUserById(other.id)); assertNotNull(AuthRepository().findUserById(owner.id))
    }

    @Test fun `concurrent transfers cannot create two owners`() = testApplication {
        server(); startApplication()
        val owner = user(); val first = user(); val second = user()
        val id = join(owner, first); join(owner, second)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val outcomes = executor.invokeAll(listOf(first, second).map { target -> Callable {
                try { FamilyOwnershipRepository().transfer(owner, id, target.id); true } catch (_: OwnershipFailure) { false }
            } })
            assertEquals(1, outcomes.count { it.get() })
            assertEquals(1, transaction { MembershipsTable.selectAll().where { (MembershipsTable.familyId eq id) and (MembershipsTable.role eq "owner") }.count() }.toInt())
            assertEquals("member", role(owner.id))
        } finally { executor.shutdownNow() }
    }

    @Test fun `database rejects a second owner and transfer invalidates old invitations`() = testApplication {
        server(); startApplication()
        val owner = user(); val next = user(); val id = join(owner, next)
        val incoming = FamilyInvitationRepository().issue(owner.id, owner.credentialVersion, "invite-${UUID.randomUUID()}@example.com")!!
        assertFailsWith<org.jetbrains.exposed.exceptions.ExposedSQLException> {
            transaction { MembershipsTable.update({ MembershipsTable.userId eq next.id }) { it[role] = "owner" } }
        }
        FamilyOwnershipRepository().transfer(owner, id, next.id)
        assertOwners(id, next.id)
        transaction { assertFalse(FamilyInviteTokensTable.selectAll().where { FamilyInviteTokensTable.familyId eq id }.any()) }
        assertTrue(incoming.token.isNotBlank())
    }

    private fun ApplicationTestBuilder.server() {
        environment { config = MapApplicationConfig("db.url" to requireNotNull(System.getenv("DB_URL")), "db.user" to requireNotNull(System.getenv("DB_USER")), "db.password" to requireNotNull(System.getenv("DB_PASSWORD"))) }
        application { configureDatabase(); configureSerialization(); configureStatusPages(); configureRouting() }
    }
    private fun user(verified: Boolean = true): UserRecord {
        val u = (AuthRepository().createUser("ownership-${UUID.randomUUID()}@example.com", "Test", PasswordHasher.hash("a long test password")) as CreateUserResult.Created).user
        if (verified) { val r = EmailVerificationRepository(); assertTrue(r.consume(r.issue(u)!!.token)) }
        return AuthRepository().findUserById(u.id)!!
    }
    private fun familyId(user: UserRecord) = UUID.fromString(FamilyRepository().getFamilyForUser(user.id)!!.id)
    private fun join(owner: UserRecord, member: UserRecord, joined: String = "2020-01-01T00:00:00Z"): UUID {
        val id = familyId(owner)
        transaction {
            MembershipsTable.deleteWhere { userId eq member.id }
            MembershipsTable.insert { it[MembershipsTable.id] = UUID.randomUUID(); it[userId] = member.id; it[familyId] = id; it[role] = "member"; it[joinedAt] = Instant.parse(joined) }
        }
        return id
    }
    private fun role(userId: UUID) = transaction { MembershipsTable.selectAll().where { MembershipsTable.userId eq userId }.single()[MembershipsTable.role] }
    private fun assertOwners(id: UUID, owner: UUID) = transaction {
        val owners = MembershipsTable.selectAll().where { (MembershipsTable.familyId eq id) and (MembershipsTable.role eq "owner") }.toList()
        assertEquals(listOf(owner), owners.map { it[MembershipsTable.userId] })
    }
    private fun HttpRequestBuilder.json(value: String) { contentType(ContentType.Application.Json); setBody(value) }
    private suspend fun ApplicationTestBuilder.transfer(session: String, owner: UUID, family: UUID, member: UUID, password: String = "a long test password") = client.post("/family/ownership/transfer") {
        bearerAuth(session); json("""{"ownerId":"$owner","familyId":"$family","memberId":"$member","password":"$password"}""")
    }
    private suspend fun ApplicationTestBuilder.deactivate(session: String, userId: UUID, preview: AccountDeactivationPreview) = client.post("/auth/account/deactivate") {
        bearerAuth(session); json(kotlinx.serialization.json.buildJsonObject {
            put("userId", kotlinx.serialization.json.JsonPrimitive(userId.toString())); put("password", kotlinx.serialization.json.JsonPrimitive("a long test password"))
            put("familyId", preview.familyId?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
            put("successorId", preview.successorId?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
        }.toString())
    }
}
