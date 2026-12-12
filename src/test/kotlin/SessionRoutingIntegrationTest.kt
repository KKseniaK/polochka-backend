package com.hse

import com.hse.auth.AuthRepository
import com.hse.auth.CreateUserResult
import com.hse.database.configureDatabase
import com.hse.security.*
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.response.respondText
import io.ktor.server.routing.*
import io.ktor.server.testing.testApplication
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.*

class SessionRoutingIntegrationTest {
    @Test
    fun `group guards handlers independently and preserves public routes`() = testApplication {
        environment { config = MapApplicationConfig(
            "db.url" to requireNotNull(System.getenv("DB_URL")),
            "db.user" to requireNotNull(System.getenv("DB_USER")),
            "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
        ) }
        application {
            configureDatabase(); configureSerialization(); configureStatusPages(); configureRouting()
            routing {
                sessionProtected {
                    // Deliberately no session lookup in this handler: the group must guard it.
                    get("/guard-test") { call.respondText("protected") }
                    get("/guard-principal") { call.respondText(call.sessionUserId().toString()) }
                }
            }
        }
        startApplication()
        val user = (AuthRepository().createUser(
            "guard-${UUID.randomUUID()}@example.com", "Guard", PasswordHasher.hash("guard test password"),
        ) as CreateUserResult.Created).user
        val sessions = SessionRepository()
        val token = sessions.createToken(user.id)
        val expired = SessionRepository(Clock.fixed(Instant.parse("2020-01-01T00:00:00Z"), ZoneOffset.UTC)).createToken(user.id)
        val revoked = sessions.createToken(user.id).also(sessions::revokeToken)
        for (invalid in listOf(null, "invalid", expired, revoked)) {
            val response = client.get("/guard-test") { if (invalid != null) bearerAuth(invalid) }
            assertEquals(HttpStatusCode.Unauthorized, response.status)
            assertTrue(response.bodyAsText().contains("invalid_token"))
        }
        assertEquals("protected", client.get("/guard-test") { bearerAuth(token) }.bodyAsText())
        assertEquals(user.id.toString(), client.get("/guard-principal") { bearerAuth(token) }.bodyAsText())
        for (path in listOf("/auth/me", "/me/profile", "/me/onboarding", "/family", "/storage/products", "/shopping/items", "/shopping/history", "/recipes", "/analytics/summary")) {
            assertEquals(HttpStatusCode.Unauthorized, client.get(path).status, path)
        }
        for (path in listOf("/auth/email/change", "/auth/email/verification/request", "/family/ownership/transfer", "/storage/products", "/shopping/items")) {
            assertEquals(HttpStatusCode.Unauthorized, client.post(path) {
                contentType(ContentType.Application.Json); setBody("{broken")
            }.status, path)
        }
        // Public endpoints must reach body validation without a session.
        for (path in listOf("/auth/login", "/auth/register", "/auth/email/confirm", "/auth/email/change/confirm")) {
            assertEquals(HttpStatusCode.BadRequest, client.post(path) {
                contentType(ContentType.Application.Json); setBody("{broken")
            }.status, path)
        }
        for (path in listOf("/", "/auth/reset-password", "/auth/verify-email", "/auth/change-email", "/family/invite")) {
            assertEquals(HttpStatusCode.OK, client.get(path) { bearerAuth("invalid") }.status, path)
        }
    }
}
