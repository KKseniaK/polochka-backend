package com.hse

import com.hse.auth.*
import com.hse.database.EmailVerificationTokensTable as Tokens
import com.hse.database.configureDatabase
import com.hse.mail.ServiceMailSender
import com.hse.i18n.configureRequestLanguage
import com.hse.profile.ProfileRepository
import com.hse.security.AuthRateLimiter
import com.hse.security.PasswordHasher
import com.hse.security.SessionRepository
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
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.*

class EmailVerificationIntegrationTest {
    @Test fun `registration queues English mail and confirmation updates me without signing in`() = testApplication {
        val mailbox = ConcurrentLinkedQueue<String>()
        server(ServiceMailSender { _, _, body -> mailbox.add(body) })
        val email = "verify-${UUID.randomUUID()}@example.com"
        val registered = client.post("/auth/register") {
            header("Accept-Language", "en"); contentType(ContentType.Application.Json)
            setBody("""{"email":"$email","password":"a long test password","displayName":"Test"}""")
        }
        assertEquals(HttpStatusCode.OK, registered.status)
        assertTrue(registered.bodyAsText().contains("\"emailVerified\":false"))
        val body = waitMail(mailbox)
        assertTrue(body.contains("expires in 1 hour"))
        val user = assertNotNull(AuthRepository().findUserByEmail(email))
        val session = SessionRepository().createToken(user.id)
        val raw = token(body)
        transaction {
            val row = Tokens.selectAll().where { Tokens.userId eq user.id }.single()
            assertEquals(64, row[Tokens.tokenHash].length)
            assertNotEquals(raw, row[Tokens.tokenHash])
        }
        assertFalse(registered.bodyAsText().contains(raw))
        assertEquals(HttpStatusCode.NoContent, confirm(raw).status)
        assertEquals(HttpStatusCode.BadRequest, confirm(raw).status)
        val me = client.get("/auth/me") { bearerAuth(session) }
        assertTrue(me.bodyAsText().contains("\"emailVerified\":true"))
        assertNotNull(SessionRepository().findUserId(session))
    }

    @Test fun `resend only addresses authenticated account and limits repeat requests`() = testApplication {
        val recipients = ConcurrentLinkedQueue<String>()
        val mailbox = ConcurrentLinkedQueue<String>()
        server(ServiceMailSender { recipient, _, body -> recipients.add(recipient); mailbox.add(body) })
        startApplication()
        val owner = user(); val other = user()
        val session = SessionRepository().createToken(owner.id)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/auth/email/verification/request").status)
        repeat(4) { index ->
            val reply = client.post("/auth/email/verification/request") {
                bearerAuth(session); contentType(ContentType.Application.Json)
                setBody("""{"email":"${other.email}"}""")
            }
            assertEquals(if (index < 3) HttpStatusCode.Accepted else HttpStatusCode.TooManyRequests, reply.status)
            if (index < 3) waitMail(mailbox) else assertNotNull(reply.headers[HttpHeaders.RetryAfter])
        }
        assertEquals(listOf(owner.email, owner.email, owner.email), recipients.toList())
        assertFalse(AuthRepository().findUserById(other.id)!!.emailVerified)
    }

    @Test fun `replacement invalidates previous token and expiry is strict at one hour`() = testApplication {
        server(); startApplication()
        val user = user()
        val clock = Clock.fixed(Instant.parse("2026-11-19T00:00:00Z"), ZoneOffset.UTC)
        val repository = EmailVerificationRepository(clock)
        val first = assertNotNull(repository.issue(user))
        val second = assertNotNull(repository.issue(user))
        assertFalse(repository.consume(first.token))
        assertFalse(EmailVerificationRepository(Clock.offset(clock, Duration.ofHours(1))).consume(second.token))
        assertFalse(AuthRepository().findUserById(user.id)!!.emailVerified)
        assertTrue(repository.consume(second.token))
        assertNull(repository.issue(AuthRepository().findUserById(user.id)!!))
    }

    @Test fun `reset and verification tokens cannot be interchanged and reset invalidates queued snapshots`() = testApplication {
        server(); startApplication()
        val user = user()
        val verification = EmailVerificationRepository()
        val reset = PasswordRecoveryRepository()
        val verifyToken = assertNotNull(verification.issue(user)).token
        val resetToken = assertNotNull(reset.issue(user.email)).token
        val hash = PasswordHasher.hash("a changed test password")
        assertFalse(verification.consume(resetToken))
        assertFalse(reset.consume(verifyToken, hash))
        assertTrue(reset.consume(resetToken, hash))
        assertFalse(verification.consume(verifyToken))
        assertNull(verification.issue(user))
        assertNotNull(verification.issue(AuthRepository().findUserById(user.id)!!))
    }

    @Test fun `changing email requires confirmation and old snapshots never become valid again`() = testApplication {
        server(); startApplication()
        val user = user()
        val repository = EmailVerificationRepository()
        assertTrue(repository.consume(assertNotNull(repository.issue(user)).token))
        val target = "changed-${UUID.randomUUID()}@example.com"
        val blocked = ProfileRepository().updateProfile(user.id, "Test", target)
        assertEquals(com.hse.profile.UpdateProfileResult.EmailChangeRequired, blocked)
        val verified = AuthRepository().findUserById(user.id)!!
        val pending = assertNotNull(repository.issue(verified, target)).token
        assertEquals(user.email, AuthRepository().findUserById(user.id)!!.email)
        assertFalse(repository.consume(pending))
        assertIs<EmailConfirmationResult.Changed>(repository.consumeResult(pending, true))
        val changed = AuthRepository().findUserById(user.id)!!
        assertTrue(changed.emailVerified); assertEquals(target, changed.email)
        assertNull(repository.issue(user))
        assertEquals(EmailConfirmationResult.Invalid, repository.consumeResult(pending, true))
    }

    @Test fun `concurrent consumers confirm exactly once`() = testApplication {
        server(); startApplication()
        val token = assertNotNull(EmailVerificationRepository().issue(user())).token
        val executor = Executors.newFixedThreadPool(4)
        try {
            val results = executor.invokeAll(List(4) { Callable { EmailVerificationRepository().consume(token) } })
            assertEquals(1, results.count { it.get() })
        } finally { executor.shutdownNow() }
    }

    @Test fun `failed mail invalidates issued token and does not verify account`() = testApplication {
        val failures = AtomicInteger()
        val mailbox = ConcurrentLinkedQueue<String>()
        server(ServiceMailSender { _, _, body -> mailbox.add(body); error("private SMTP details") }, failures)
        startApplication()
        val user = user()
        val session = SessionRepository().createToken(user.id)
        assertEquals(HttpStatusCode.Accepted, client.post("/auth/email/verification/request") { bearerAuth(session) }.status)
        val raw = token(waitMail(mailbox))
        withTimeout(5000) { while (failures.get() == 0) delay(10) }
        assertFalse(EmailVerificationRepository().consume(raw))
        assertFalse(AuthRepository().findUserById(user.id)!!.emailVerified)
    }

    @Test fun `disabled mail does not prevent registration and resend reports unavailable`() = testApplication {
        server(); startApplication()
        val registered = client.post("/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"disabled-${UUID.randomUUID()}@example.com","password":"a long test password","displayName":"Test"}""")
        }
        assertEquals(HttpStatusCode.OK, registered.status)
        assertTrue(registered.bodyAsText().contains("\"emailVerified\":false"))
        val user = user()
        val session = SessionRepository().createToken(user.id)
        assertEquals(HttpStatusCode.ServiceUnavailable, client.post("/auth/email/verification/request") { bearerAuth(session) }.status)
        assertFalse(AuthRepository().findUserById(user.id)!!.emailVerified)
    }

    @Test fun `local configured module writes Russian verification mail and token cannot verify another user`() {
        val directory = java.nio.file.Files.createTempDirectory("polochka-verification-")
        try {
            testApplication {
                environment { config = MapApplicationConfig(
                    "db.url" to requireNotNull(System.getenv("DB_URL")),
                    "db.user" to requireNotNull(System.getenv("DB_USER")),
                    "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
                    "mail.mode" to "local", "mail.localDirectory" to directory.toString(),
                    "auth.passwordResetLink" to "polochka://auth/reset-password",
                ) }
                application { configureDatabase(); configureSerialization(); configureStatusPages(); configureRouting() }
                startApplication()
                val owner = user(); val other = user()
                assertEquals(HttpStatusCode.Accepted, client.post("/auth/email/verification/request") {
                    bearerAuth(SessionRepository().createToken(owner.id))
                }.status)
                val body = withTimeout(5000) {
                    var text = ""
                    while (!text.contains("Ссылка действует 1 час")) {
                        delay(10)
                        text = java.nio.file.Files.list(directory).use { files ->
                            files.filter { it.toString().endsWith(".txt") }.findFirst()
                                .map { java.nio.file.Files.readString(it) }.orElse("")
                        }
                    }
                    text
                }
                assertTrue(body.contains("polochka://auth/verify-email#token="))
                assertEquals(HttpStatusCode.NoContent, client.post("/auth/email/confirm") {
                    bearerAuth(SessionRepository().createToken(other.id))
                    contentType(ContentType.Application.Json); setBody("""{"token":"${token(body)}"}""")
                }.status)
                assertTrue(AuthRepository().findUserById(owner.id)!!.emailVerified)
                assertFalse(AuthRepository().findUserById(other.id)!!.emailVerified)
            }
        } finally {
            java.nio.file.Files.list(directory).use { files -> files.forEach { java.nio.file.Files.deleteIfExists(it) } }
            java.nio.file.Files.deleteIfExists(directory)
        }
    }

    private fun ApplicationTestBuilder.server(sender: ServiceMailSender? = null, failures: AtomicInteger = AtomicInteger()) {
        environment { config = MapApplicationConfig(
            "db.url" to requireNotNull(System.getenv("DB_URL")),
            "db.user" to requireNotNull(System.getenv("DB_USER")),
            "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
        ) }
        application {
            configureDatabase(); configureSerialization(); configureStatusPages(); configureRequestLanguage()
            val service = EmailVerificationService(EmailVerificationRepository(), sender, "polochka://auth/verify-email") { failures.incrementAndGet() }
            monitor.subscribe(ApplicationStopped) { service.close() }
            val limiter = AuthRateLimiter()
            routing { authRoutes(limiter = limiter, verification = service); emailVerificationRoutes(service, limiter) }
        }
    }
    private fun user() = (AuthRepository().createUser("verify-${UUID.randomUUID()}@example.com", "Test", PasswordHasher.hash("a long test password")) as CreateUserResult.Created).user
    private suspend fun ApplicationTestBuilder.confirm(token: String) = client.post("/auth/email/confirm") {
        contentType(ContentType.Application.Json); setBody("""{"token":"$token"}""")
    }
    private suspend fun waitMail(mailbox: ConcurrentLinkedQueue<String>): String = withTimeout(5000) {
        var body = mailbox.poll()
        while (body == null) { delay(10); body = mailbox.poll() }
        body
    }
    private fun token(body: String) = body.substringAfter("#token=").lineSequence().first().trim()
}
