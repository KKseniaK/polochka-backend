package com.hse

import com.hse.auth.*
import com.hse.database.PasswordResetTokensTable
import com.hse.database.configureDatabase
import com.hse.mail.LocalServiceMailSender
import com.hse.mail.ServiceMailSender
import com.hse.security.AuthRateLimiter
import com.hse.security.PasswordHasher
import com.hse.security.SessionRepository
import io.ktor.client.request.post
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.*

class PasswordRecoveryIntegrationTest {
    @Test
    fun `configured local mail completes the HTTP recovery flow in the requested language`() {
        val directory = Files.createTempDirectory("polochka-local-flow-")
        try {
            testApplication {
                environment { config = MapApplicationConfig(
                    "db.url" to requireNotNull(System.getenv("DB_URL")),
                    "db.user" to requireNotNull(System.getenv("DB_USER")),
                    "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
                    "mail.mode" to "local",
                    "mail.localDirectory" to directory.toString(),
                    "auth.passwordResetLink" to "polochka://auth/reset-password",
                ) }
                application {
                    configureDatabase(); configureSerialization(); configureStatusPages(); configureRouting()
                }
                startApplication()
                val account = user()
                assertEquals(HttpStatusCode.Accepted, client.post("/auth/password/forgot") {
                    header("Accept-Language", "en")
                    contentType(ContentType.Application.Json)
                    setBody("""{"email":"${account.email}"}""")
                }.status)
                val body = withTimeout(5000) {
                    var plain = Files.list(directory).use { files -> files.filter { it.toString().endsWith(".txt") }.findFirst().orElse(null) }
                    while (plain == null || !Files.readString(plain).contains("expires in 15 minutes")) {
                        delay(10)
                        plain = Files.list(directory).use { files -> files.filter { it.toString().endsWith(".txt") }.findFirst().orElse(null) }
                    }
                    Files.readString(plain)
                }
                assertEquals(HttpStatusCode.NoContent, client.post("/auth/password/reset") {
                    contentType(ContentType.Application.Json)
                    setBody(resetBody(token(body), "a new local test password"))
                }.status)
                assertTrue(PasswordHasher.matches("a new local test password", AuthRepository().findUserById(account.id)!!.passwordHash))
            }
        } finally {
            Files.list(directory).use { files -> files.forEach { Files.deleteIfExists(it) } }
            Files.deleteIfExists(directory)
        }
    }

    @Test
    fun `forgot response is identical for unknown and known accounts and never contains a token`() = testApplication {
        val mailbox = ConcurrentLinkedQueue<String>()
        configureServer(ServiceMailSender { _, _, body -> mailbox.add(body) })
        startApplication()
        val user = user()
        val unknown = client.post("/auth/password/forgot") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"missing-${UUID.randomUUID()}@example.com"}""")
        }
        val known = client.post("/auth/password/forgot") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"${user.email}"}""")
        }
        assertEquals(HttpStatusCode.Accepted, unknown.status)
        assertEquals(unknown.status, known.status)
        assertEquals(unknown.bodyAsText(), known.bodyAsText())
        assertTrue(known.bodyAsText().contains("\"message\":"))
        val body = waitMail(mailbox)
        val token = token(body)
        assertTrue(PasswordRecoveryRepository.isValidToken(token))
        assertFalse(known.bodyAsText().contains(token))
        transaction {
            val row = PasswordResetTokensTable.selectAll().where { PasswordResetTokensTable.userId eq user.id }.single()
            assertEquals(64, row[PasswordResetTokensTable.tokenHash].length)
            assertFalse(row[PasswordResetTokensTable.tokenHash] == token)
        }
    }

    @Test
    fun `reset changes password once revokes all sessions and rejects stale login snapshots`() = testApplication {
        configureServer()
        startApplication()
        val user = user()
        val sessions = SessionRepository()
        val first = sessions.createToken(user.id)
        val second = sessions.createToken(user.id)
        val recovery = PasswordRecoveryRepository()
        val issued = assertNotNull(recovery.issue(user.email))
        val candidate = "new password long enough"
        val badPassword = client.post("/auth/password/reset") {
            contentType(ContentType.Application.Json)
            setBody(resetBody(issued.token, "short"))
        }
        assertEquals(HttpStatusCode.BadRequest, badPassword.status)
        assertNotNull(sessions.findUserId(first))
        val response = client.post("/auth/password/reset") {
            contentType(ContentType.Application.Json); setBody(resetBody(issued.token, candidate))
        }
        assertEquals(HttpStatusCode.NoContent, response.status)
        assertNull(sessions.findUserId(first)); assertNull(sessions.findUserId(second))
        assertNull(AuthRepository().issueSessionIfPasswordUnchanged(user))
        assertFalse(recovery.consume(issued.token, PasswordHasher.hash(candidate)))
        val updated = assertNotNull(AuthRepository().findUserById(user.id))
        assertTrue(PasswordHasher.matches(candidate, updated.passwordHash))
        assertFalse(PasswordHasher.matches("old password long enough", updated.passwordHash))
        for ((password, status) in listOf("old password long enough" to HttpStatusCode.Unauthorized, candidate to HttpStatusCode.OK)) {
            assertEquals(status, client.post("/auth/login") {
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("email", user.email); put("password", password) }.toString())
            }.status)
        }
    }

    @Test
    fun `a replacement link invalidates the first and expiry at fifteen minutes is strict`() = testApplication {
        configureServer(); startApplication()
        val user = user()
        val clock = Clock.fixed(Instant.parse("2026-11-19T00:00:00Z"), ZoneOffset.UTC)
        val recovery = PasswordRecoveryRepository(clock)
        val first = assertNotNull(recovery.issue(user.email))
        val second = assertNotNull(recovery.issue(user.email))
        val hash = PasswordHasher.hash("new password long enough")
        assertFalse(recovery.consume(first.token, hash))
        val expired = PasswordRecoveryRepository(Clock.offset(clock, Duration.ofMinutes(15)))
        assertFalse(expired.consume(second.token, hash))
        assertTrue(PasswordHasher.matches("old password long enough", AuthRepository().findUserById(user.id)!!.passwordHash))
    }

    @Test
    fun `concurrent reset and old password session issuance leave no old sessions`() = testApplication {
        configureServer(); startApplication()
        val user = user()
        val token = assertNotNull(PasswordRecoveryRepository().issue(user.email)).token
        val hash = PasswordHasher.hash("new password long enough")
        val executor = Executors.newFixedThreadPool(6)
        try {
            val tasks = (1..6).flatMap {
                listOf(
                    Callable<Pair<Boolean, String?>> { PasswordRecoveryRepository().consume(token, hash) to null },
                    Callable<Pair<Boolean, String?>> { false to AuthRepository().issueSessionIfPasswordUnchanged(user) },
                )
            }
            val results = executor.invokeAll(tasks).map { it.get() }
            assertEquals(1, results.count { it.first })
            for (issued in results.mapNotNull { it.second }) assertNull(SessionRepository().findUserId(issued))
        } finally { executor.shutdownNow() }
    }

    @Test
    fun `mail delivery failure invalidates the issued link without changing password`() = testApplication {
        val mailbox = ConcurrentLinkedQueue<String>()
        val failures = AtomicInteger()
        configureServer(ServiceMailSender { _, _, body -> mailbox.add(body); error("SMTP test failure") }, failures)
        startApplication()
        val user = user()
        assertEquals(HttpStatusCode.Accepted, client.post("/auth/password/forgot") {
            contentType(ContentType.Application.Json); setBody("""{"email":"${user.email}"}""")
        }.status)
        val token = token(waitMail(mailbox))
        withTimeout(5000) { while (failures.get() == 0) delay(10) }
        assertFalse(PasswordRecoveryRepository().consume(token, PasswordHasher.hash("new password long enough")))
        assertTrue(PasswordHasher.matches("old password long enough", AuthRepository().findUserById(user.id)!!.passwordHash))
    }

    @Test
    fun `unknown emails are rate limited independently of login and disabled delivery is explicit`() = testApplication {
        configureServer()
        val email = "missing-${UUID.randomUUID()}@example.com"
        repeat(4) { index ->
            val response = client.post("/auth/password/forgot") {
                contentType(ContentType.Application.Json); setBody("""{"email":"$email"}""")
            }
            assertEquals(if (index < 3) HttpStatusCode.ServiceUnavailable else HttpStatusCode.TooManyRequests, response.status)
            if (index == 3) {
                assertTrue(response.headers["Retry-After"]!!.toLong() in 1..900)
                assertTrue(response.bodyAsText().contains("\"code\":\"too_many_attempts_try_again_later\""))
            }
        }
    }

    @Test
    fun `local sender writes a real MIME message with the link without SMTP`() {
        val directory = Files.createTempDirectory("polochka-mail-test-")
        try {
            LocalServiceMailSender(directory, "no-reply@polochka.local").send("test@example.com", "Восстановление", "polochka://auth/reset-password#token=test")
            val files = Files.list(directory).use { it.toList() }
            assertEquals(2, files.size)
            val mime = files.single { it.toString().endsWith(".eml") }
            val plain = files.single { it.toString().endsWith(".txt") }
            assertTrue(Files.readString(plain).contains("#token=test"))
            Files.newInputStream(mime).use { input ->
                val message = jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(java.util.Properties()), input)
                assertEquals("Восстановление", message.subject)
                assertTrue(message.content.toString().contains("#token=test"))
            }
            files.forEach { Files.delete(it) }
        } finally {
            Files.list(directory).use { stream -> stream.forEach { Files.deleteIfExists(it) } }
            Files.deleteIfExists(directory)
        }
    }

    private fun ApplicationTestBuilder.configureServer(sender: ServiceMailSender? = null, failures: AtomicInteger = AtomicInteger()) {
        environment { config = MapApplicationConfig(
            "db.url" to requireNotNull(System.getenv("DB_URL")),
            "db.user" to requireNotNull(System.getenv("DB_USER")),
            "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
        ) }
        application {
            configureDatabase(); configureSerialization(); configureStatusPages()
            val service = PasswordRecoveryService(PasswordRecoveryRepository(), sender, "polochka://auth/reset-password") { failures.incrementAndGet() }
            monitor.subscribe(ApplicationStopped) { service.close() }
            routing { authRoutes(); passwordRecoveryRoutes(service, AuthRateLimiter()) }
        }
    }

    private fun user(): UserRecord = (AuthRepository().createUser("recovery-${UUID.randomUUID()}@example.com", "Recovery test", PasswordHasher.hash("old password long enough")) as CreateUserResult.Created).user
    private suspend fun waitMail(mailbox: ConcurrentLinkedQueue<String>): String = withTimeout(5000) {
        var message = mailbox.poll()
        while (message == null) { delay(10); message = mailbox.poll() }
        message
    }
    private fun token(body: String): String = body.substringAfter("#token=").lineSequence().first().trim()
    private fun resetBody(token: String, password: String) = buildJsonObject { put("token", token); put("password", password) }.toString()
}
