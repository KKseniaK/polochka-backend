package com.hse

import com.hse.auth.AuthRepository
import com.hse.auth.CreateUserResult
import com.hse.database.SessionsTable
import com.hse.database.configureDatabase
import com.hse.security.PasswordHasher
import com.hse.security.SessionRepository
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionIntegrationTest {
    @Test
    fun `sessions persist across application restart and logout revokes only one device`() {
        lateinit var firstToken: String
        lateinit var secondToken: String
        val email = "session-${UUID.randomUUID()}@example.com"
        testApplication {
            configureTestServer()
            val registration = client.post("/auth/register") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"$email","password":"test-password-long","displayName":"Session test"}""")
            }
            assertEquals(HttpStatusCode.OK, registration.status)
            firstToken = tokenFrom(registration.bodyAsText())
            val login = client.post("/auth/login") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"$email","password":"test-password-long"}""")
            }
            assertEquals(HttpStatusCode.OK, login.status)
            secondToken = tokenFrom(login.bodyAsText())
            assertNotEquals(firstToken, secondToken)
        }
        testApplication {
            configureTestServer()
            assertEquals(HttpStatusCode.OK, client.get("/auth/me") {
                header("Authorization", "Bearer $firstToken")
            }.status)
            assertEquals(HttpStatusCode.NoContent, client.post("/auth/logout") {
                header("Authorization", "Bearer $firstToken")
            }.status)
            assertEquals(HttpStatusCode.Unauthorized, client.get("/auth/me") {
                header("Authorization", "Bearer $firstToken")
            }.status)
            assertEquals(HttpStatusCode.OK, client.get("/auth/me") {
                header("Authorization", "bEaReR $secondToken")
            }.status)
            // A retried logout remains successful after the original session was removed.
            assertEquals(HttpStatusCode.NoContent, client.post("/auth/logout") {
                header("Authorization", "Bearer $firstToken")
            }.status)
            assertEquals(HttpStatusCode.Unauthorized, client.post("/auth/logout").status)
        }
    }

    @Test
    fun `session expiry uses server time and stores hashes instead of bearer tokens`() = testApplication {
        configureTestServer()
        startApplication()
        val result = AuthRepository().createUser(
            "expiry-${UUID.randomUUID()}@example.com", "Expiry test", PasswordHasher.hash("test-password")
        ) as CreateUserResult.Created
        val now = Instant.parse("2026-11-19T00:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val sessions = SessionRepository(clock, Duration.ofMinutes(10))
        val token = sessions.createToken(result.user.id)
        assertEquals(result.user.id, sessions.findUserId(token))
        assertNotNull(SessionRepository(clock).findUserId(token))
        assertNull(SessionRepository(Clock.offset(clock, Duration.ofMinutes(10))).findUserId(token))
        assertNull(sessions.findUserId("local-test-token"))
        assertNull(sessions.findUserId("A".repeat(43)))
        transaction {
            val rows = SessionsTable.selectAll().where { SessionsTable.userId eq result.user.id }.toList()
            assertEquals(1, rows.size)
            val stored = rows.single()[SessionsTable.tokenHash]
            assertNotEquals(token, stored)
            assertEquals(64, stored.length)
            assertFalse(stored.contains(token))
            assertTrue(rows.single()[SessionsTable.expiresAt].isAfter(now))
        }
    }

    private fun ApplicationTestBuilder.configureTestServer() {
        environment {
            config = MapApplicationConfig(
                "db.url" to requireNotNull(System.getenv("DB_URL")),
                "db.user" to requireNotNull(System.getenv("DB_USER")),
                "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
            )
        }
        application {
            configureDatabase()
            configureSerialization()
            configureStatusPages()
            configureRouting()
        }
    }

    private fun tokenFrom(body: String): String =
        Json.parseToJsonElement(body).jsonObject.getValue("token").jsonPrimitive.content
}
