package com.hse

import com.hse.auth.*
import com.hse.database.*
import com.hse.family.*
import com.hse.i18n.configureRequestLanguage
import com.hse.mail.ServiceMailSender
import com.hse.profile.profileRoutes
import com.hse.security.*
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.routing.routing
import io.ktor.server.testing.*
import java.time.*
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.Callable
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.*

class MailCompletionIntegrationTest {
    private class Letter(val email: String, val subject: String, val body: String)

    @Test fun `email change requires password preserves old address then revokes sessions and notifies old address`() = testApplication {
        val letters = ConcurrentLinkedQueue<Letter>()
        server(ServiceMailSender { email, subject, body -> letters.add(Letter(email, subject, body)) })
        startApplication()
        val user = user(verified = true)
        val token = SessionRepository().createToken(user.id)
        val second = SessionRepository().createToken(user.id)
        val reset = PasswordRecoveryRepository().issue(user.email)!!
        val target = "new-${UUID.randomUUID()}@example.com"
        assertEquals(HttpStatusCode.Conflict, client.put("/me/profile") {
            bearerAuth(token); json("""{"displayName":"Changed","email":"$target"}""")
        }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post("/auth/email/change") {
            bearerAuth(token); json("""{"email":"$target","password":"incorrect"}""")
        }.status)
        assertNotNull(SessionRepository().findUserId(token))
        assertEquals(HttpStatusCode.Accepted, client.post("/auth/email/change") {
            bearerAuth(token); header("Accept-Language", "en")
            json("""{"email":"$target","password":"a long test password"}""")
        }.status)
        val letter = waitLetter(letters)
        assertEquals(target, letter.email); assertTrue(letter.body.contains("old address stays active"))
        assertEquals(user.email, AuthRepository().findUserById(user.id)!!.email)
        val raw = token(letter.body)
        assertEquals(HttpStatusCode.BadRequest, confirm(raw, change = false).status)
        val result = confirm(raw, change = true)
        assertEquals(HttpStatusCode.OK, result.status); assertTrue(result.bodyAsText().contains(user.id.toString()))
        assertNull(SessionRepository().findUserId(token)); assertNull(SessionRepository().findUserId(second))
        assertFalse(PasswordRecoveryRepository().consume(reset.token, PasswordHasher.hash("another long password")))
        val current = AuthRepository().findUserById(user.id)!!
        assertTrue(current.emailVerified); assertEquals(target, current.email)
        assertEquals(user.email, waitLetter(letters).email)
        assertEquals(HttpStatusCode.BadRequest, confirm(raw, change = true).status)
    }

    @Test fun `occupied target at confirmation cannot partially change account or revoke sessions`() = testApplication {
        server(); startApplication()
        val user = user(verified = true)
        val target = "occupied-${UUID.randomUUID()}@example.com"
        val token = SessionRepository().createToken(user.id)
        val repository = EmailVerificationRepository()
        val issued = repository.issue(user, target)!!
        AuthRepository().createUser(target, "Other", PasswordHasher.hash("a long test password"))
        assertEquals(EmailConfirmationResult.AddressUnavailable, repository.consumeResult(issued.token, true))
        assertEquals(user.email, AuthRepository().findUserById(user.id)!!.email)
        assertNotNull(SessionRepository().findUserId(token))
    }

    @Test fun `password reset invalidates pending email change and stale queued request`() = testApplication {
        server(); startApplication()
        val user = user(verified = true)
        val repository = EmailVerificationRepository()
        val target = "pending-${UUID.randomUUID()}@example.com"
        val issued = repository.issue(user, target)!!
        val recovery = PasswordRecoveryRepository()
        assertTrue(recovery.consume(recovery.issue(user.email)!!.token, PasswordHasher.hash("a different long password")))
        assertEquals(EmailConfirmationResult.Invalid, repository.consumeResult(issued.token, true))
        assertNull(repository.issue(user, target))
        assertEquals(user.email, AuthRepository().findUserById(user.id)!!.email)
    }

    @Test fun `only verified owners can send invitations and API never returns invitation token`() = testApplication {
        val letters = ConcurrentLinkedQueue<Letter>()
        server(ServiceMailSender { email, subject, body -> letters.add(Letter(email, subject, body)) })
        startApplication()
        val owner = user()
        val recipient = user(verified = true)
        val session = SessionRepository().createToken(owner.id)
        assertEquals(HttpStatusCode.Forbidden, invite(session, recipient.email).status)
        verify(owner)
        val result = invite(session, recipient.email)
        assertEquals(HttpStatusCode.Accepted, result.status)
        val letter = waitLetter(letters)
        assertEquals(recipient.email, letter.email)
        val raw = token(letter.body)
        assertFalse(result.bodyAsText().contains(raw))
        transaction {
            val row = FamilyInviteTokensTable.selectAll().where { FamilyInviteTokensTable.inviterId eq owner.id }.single()
            assertEquals(64, row[FamilyInviteTokensTable.tokenHash].length)
            assertNotEquals(raw, row[FamilyInviteTokensTable.tokenHash])
        }
        assertTrue(letter.body.contains("72"))
    }

    @Test fun `accept requires matching verified email consent and leaves old data archived`() = testApplication {
        server(); startApplication()
        val owner = user(verified = true); val recipient = user(); val stranger = user(verified = true)
        val repository = FamilyInvitationRepository()
        val issued = repository.issue(owner.id, owner.credentialVersion, recipient.email)!!
        val recipientSession = SessionRepository().createToken(recipient.id)
        val oldFamily = FamilyRepository().getFamilyForUser(recipient.id)!!.id
        val oldItem = com.hse.shopping.ShoppingRepository().addItem(recipient.id, com.hse.shopping.CreateShoppingItemRequest("old family data"))!!
        assertEquals(HttpStatusCode.Forbidden, accept(recipientSession, issued.token, true).status)
        verify(recipient)
        val otherSession = SessionRepository().createToken(stranger.id)
        assertEquals(HttpStatusCode.Gone, accept(otherSession, issued.token, true).status)
        assertEquals(HttpStatusCode.Conflict, accept(recipientSession, issued.token, false).status)
        val preview = client.post("/family/invitations/preview") { bearerAuth(recipientSession); json("""{"token":"${issued.token}"}""") }
        assertEquals(HttpStatusCode.OK, preview.status); assertTrue(preview.bodyAsText().contains("\"needsLeaveConfirmation\":true"))
        val result = accept(recipientSession, issued.token, true)
        assertEquals(HttpStatusCode.OK, result.status)
        assertEquals(FamilyRepository().getFamilyForUser(owner.id)!!.id, FamilyRepository().getFamilyForUser(recipient.id)!!.id)
        assertEquals(HttpStatusCode.Gone, accept(recipientSession, issued.token, true).status)
        transaction {
            assertEquals("archived", FamiliesTable.selectAll().where { FamiliesTable.id eq UUID.fromString(oldFamily) }.single()[FamiliesTable.status])
            assertNotNull(ShoppingItemsTable.selectAll().where { ShoppingItemsTable.publicId eq oldItem.id }.firstOrNull())
        }
        assertFalse(com.hse.shopping.ShoppingRepository().getItems(recipient.id).any { it.id == oldItem.id })
    }

    @Test fun `owner with members cannot abandon family and failed accept keeps membership`() = testApplication {
        server(); startApplication()
        val inviter = user(verified = true); val recipient = user(verified = true); val member = user(verified = true)
        val oldFamily = UUID.fromString(FamilyRepository().getFamilyForUser(recipient.id)!!.id)
        transaction {
            MembershipsTable.deleteWhere { userId eq member.id }
            MembershipsTable.insert { it[id] = UUID.randomUUID(); it[userId] = member.id; it[familyId] = oldFamily; it[role] = "member" }
        }
        val repository = FamilyInvitationRepository()
        val issued = repository.issue(inviter.id, inviter.credentialVersion, recipient.email)!!
        val failure = assertFailsWith<InvitationFailure> { repository.accept(recipient.id, issued.token, true) }
        assertEquals(ApiError.FAMILY_OWNER_CANNOT_LEAVE, failure.error)
        assertEquals(oldFamily.toString(), FamilyRepository().getFamilyForUser(recipient.id)!!.id)
    }

    @Test fun `invitation replacement expiry and changed inviter credentials invalidate old links`() = testApplication {
        server(); startApplication()
        val owner = user(verified = true); val recipient = user(verified = true)
        val clock = Clock.fixed(Instant.parse("2026-11-19T00:00:00Z"), ZoneOffset.UTC)
        val repository = FamilyInvitationRepository(clock)
        val old = repository.issue(owner.id, owner.credentialVersion, recipient.email)!!
        val current = repository.issue(owner.id, owner.credentialVersion, recipient.email)!!
        assertFailsWith<InvitationFailure> { repository.preview(recipient.id, old.token) }
        assertFailsWith<InvitationFailure> { FamilyInvitationRepository(Clock.offset(clock, Duration.ofHours(72))).preview(recipient.id, current.token) }
        val reset = PasswordRecoveryRepository()
        assertTrue(reset.consume(reset.issue(owner.email)!!.token, PasswordHasher.hash("a different long password")))
        assertFailsWith<InvitationFailure> { repository.accept(recipient.id, current.token, true) }
        assertNull(repository.issue(owner.id, owner.credentialVersion, recipient.email))
    }

    @Test fun `concurrent invitation acceptance succeeds only once`() = testApplication {
        server(); startApplication()
        val owner = user(verified = true); val recipient = user(verified = true)
        val repository = FamilyInvitationRepository()
        val token = repository.issue(owner.id, owner.credentialVersion, recipient.email)!!.token
        val executor = Executors.newFixedThreadPool(4)
        try {
            val results = executor.invokeAll(List(4) { Callable {
                try { repository.accept(recipient.id, token, true); true } catch (_: InvitationFailure) { false }
            } })
            assertEquals(1, results.count { it.get() })
        } finally { executor.shutdownNow() }
    }

    @Test fun `failed invitation sending invalidates the link`() = testApplication {
        val letters = ConcurrentLinkedQueue<Letter>(); val failures = AtomicInteger()
        server(ServiceMailSender { email, subject, body -> letters.add(Letter(email, subject, body)); error("private details") }, failures)
        startApplication()
        val owner = user(verified = true); val recipient = user(verified = true)
        assertEquals(HttpStatusCode.Accepted, invite(SessionRepository().createToken(owner.id), recipient.email).status)
        val raw = token(waitLetter(letters).body)
        withTimeout(5000) { while (failures.get() == 0) delay(10) }
        assertFailsWith<InvitationFailure> { FamilyInvitationRepository().preview(recipient.id, raw) }
    }

    private fun ApplicationTestBuilder.server(sender: ServiceMailSender? = null, failures: AtomicInteger = AtomicInteger()) {
        environment { config = MapApplicationConfig(
            "db.url" to requireNotNull(System.getenv("DB_URL")), "db.user" to requireNotNull(System.getenv("DB_USER")),
            "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
        ) }
        application {
            configureDatabase(); configureSerialization(); configureStatusPages(); configureRequestLanguage()
            val mail = EmailVerificationService(EmailVerificationRepository(), sender, "polochka://auth/verify-email", "polochka://auth/change-email") { failures.incrementAndGet() }
            val familyMail = FamilyInvitationService(FamilyInvitationRepository(), sender, "polochka://family/invite") { failures.incrementAndGet() }
            monitor.subscribe(ApplicationStopped) { mail.close(); familyMail.close() }
            routing { authRoutes(); emailVerificationRoutes(mail, AuthRateLimiter()); profileRoutes(); familyRoutes(mail = familyMail) }
        }
    }
    private fun user(verified: Boolean = false): UserRecord {
        val user = (AuthRepository().createUser("completion-${UUID.randomUUID()}@example.com", "Test", PasswordHasher.hash("a long test password")) as CreateUserResult.Created).user
        if (verified) verify(user)
        return AuthRepository().findUserById(user.id)!!
    }
    private fun verify(user: UserRecord) { val r = EmailVerificationRepository(); assertTrue(r.consume(r.issue(user)!!.token)) }
    private fun HttpRequestBuilder.json(body: String) { contentType(ContentType.Application.Json); setBody(body) }
    private suspend fun ApplicationTestBuilder.confirm(raw: String, change: Boolean) = client.post(if (change) "/auth/email/change/confirm" else "/auth/email/confirm") { json("""{"token":"$raw"}""") }
    private suspend fun ApplicationTestBuilder.invite(session: String, email: String) = client.post("/family/invitations") { bearerAuth(session); json("""{"email":"$email"}""") }
    private suspend fun ApplicationTestBuilder.accept(session: String, raw: String, leave: Boolean) = client.post("/family/invitations/accept") { bearerAuth(session); json("""{"token":"$raw","leaveCurrentFamily":$leave}""") }
    private suspend fun waitLetter(queue: ConcurrentLinkedQueue<Letter>): Letter = withTimeout(5000) {
        var letter = queue.poll(); while (letter == null) { delay(10); letter = queue.poll() }; letter
    }
    private fun token(body: String) = body.substringAfter("#token=").lineSequence().first().trim()
}
