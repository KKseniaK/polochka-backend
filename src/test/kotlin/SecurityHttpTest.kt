package com.hse

import com.hse.security.PasswordHasher
import com.hse.security.TokenStorage
import com.hse.security.authenticatedUserId
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SecurityHttpTest {
    @Test
    fun `bearer scheme accepts mixed case but rejects unrelated schemes`() = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            routing {
                get("/identity") {
                    call.respondText(call.authenticatedUserId()?.toString() ?: "anonymous")
                }
            }
        }
        val userId = UUID.randomUUID()
        val token = TokenStorage.createToken(userId)
        for (scheme in listOf("Bearer", "bearer", "bEaReR")) {
            val response = client.get("/identity") { header("Authorization", "$scheme $token") }
            assertEquals(userId.toString(), response.bodyAsText())
        }
        for (headerValue in listOf("Basic $token", "Bearer", "Bearer ", "Bearer invalid")) {
            val response = client.get("/identity") { header("Authorization", headerValue) }
            assertEquals("anonymous", response.bodyAsText())
        }
    }

    @Test
    fun `error responses hide exception details and preserve bad request status`() = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            configureSerialization()
            configureStatusPages()
            routing {
                get("/failure") { error("private-database-detail") }
                get("/invalid") { throw BadRequestException("private-input-detail") }
            }
        }
        val failure = client.get("/failure")
        assertEquals(HttpStatusCode.InternalServerError, failure.status)
        assertFalse(failure.bodyAsText().contains("private-database-detail"))
        val invalid = client.get("/invalid")
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
        assertFalse(invalid.bodyAsText().contains("private-input-detail"))
    }

    @Test
    fun `invalid stored password hash fails authentication without throwing`() {
        assertFalse(PasswordHasher.matches("password", "manual-test-user"))
        assertFalse(PasswordHasher.matches("password", ""))
        val hash = PasswordHasher.hash("correct password")
        assertTrue(PasswordHasher.matches("correct password", hash))
        assertFalse(PasswordHasher.matches("wrong password", hash))
    }
}
