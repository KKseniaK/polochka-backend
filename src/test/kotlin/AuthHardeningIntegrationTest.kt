package com.hse

import com.hse.auth.AuthRepository
import com.hse.auth.CreateUserResult
import com.hse.database.AuthRateLimitsTable
import com.hse.database.configureDatabase
import com.hse.security.AuthAttemptLimit
import com.hse.security.AuthRateLimiter
import com.hse.security.PasswordHasher
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.client.request.header
import io.ktor.client.request.setBody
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
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthHardeningIntegrationTest {
    @Test
    fun `registration validates inputs and preserves legacy login`() = testApplication {
        configureTestServer()
        startApplication()
        val invalid = listOf(
            Triple("bad-address", "a sufficiently long password", "Name"),
            Triple("a@example.com", "short", "Name"),
            Triple("a@example.com", "я".repeat(37), "Name"),
            Triple("a@example.com", "a sufficiently long password", "a".repeat(81)),
            Triple("a@example.com", "a sufficiently long password", ""),
        )
        for ((email, password, name) in invalid) {
            assertEquals(HttpStatusCode.BadRequest, client.post("/auth/register") {
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("email", email); put("password", password); put("displayName", name) }.toString())
            }.status)
        }
        val email = "legacy-${UUID.randomUUID()}@example.com"
        assertTrue(AuthRepository().createUser(email, "Legacy", PasswordHasher.hash("old123")) is CreateUserResult.Created)
        assertEquals(HttpStatusCode.OK, client.post("/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("email", " ${email.uppercase()} "); put("password", "old123") }.toString())
        }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("email", email); put("password", "x".repeat(73)) }.toString())
        }.status)
    }

    @Test
    fun `unknown accounts are limited with retry header and spoofed forwarded address does not reset account bucket`() = testApplication {
        configureTestServer()
        val email = "missing-${UUID.randomUUID()}@example.com"
        repeat(11) { attempt ->
            val response = client.post("/auth/login") {
                contentType(ContentType.Application.Json)
                header("X-Forwarded-For", "192.0.2.$attempt")
                setBody(buildJsonObject { put("email", if (attempt % 2 == 0) email else email.uppercase()); put("password", "wrong-password") }.toString())
            }
            assertEquals(if (attempt < 10) HttpStatusCode.Unauthorized else HttpStatusCode.TooManyRequests, response.status)
            if (attempt == 10) {
                assertTrue(response.headers["Retry-After"]!!.toLong() in 1..900)
                assertTrue(response.bodyAsText().contains("\"code\":\"too_many_attempts_try_again_later\""))
            }
        }
    }

    @Test
    fun `rate limits survive repository recreation expire and store no raw identity`() = testApplication {
        configureTestServer()
        startApplication()
        val now = Instant.parse("2026-11-19T00:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val identity = "rate-${UUID.randomUUID()}@example.com"
        val limit = AuthAttemptLimit(2, Duration.ofMinutes(5))
        assertNull(AuthRateLimiter(clock).retryAfterSeconds("test", identity, limit))
        assertNull(AuthRateLimiter(clock).retryAfterSeconds("test", identity, limit))
        assertEquals(300L, AuthRateLimiter(clock).retryAfterSeconds("test", identity, limit))
        assertNull(AuthRateLimiter(Clock.offset(clock, Duration.ofMinutes(5))).retryAfterSeconds("test", identity, limit))
        transaction {
            val rows = AuthRateLimitsTable.selectAll().toList()
            assertTrue(rows.isNotEmpty())
            assertTrue(rows.all { it[AuthRateLimitsTable.bucketHash].length == 64 })
            assertFalse(rows.any { it[AuthRateLimitsTable.bucketHash].contains(identity) })
        }
    }

    @Test
    fun `concurrent requests cannot exceed the bucket admission limit`() = testApplication {
        configureTestServer()
        startApplication()
        val limiter = AuthRateLimiter()
        val limit = AuthAttemptLimit(5, Duration.ofMinutes(1))
        val identity = UUID.randomUUID().toString()
        val executor = Executors.newFixedThreadPool(8)
        try {
            val results = executor.invokeAll((1..16).map {
                Callable { limiter.retryAfterSeconds("parallel-test", identity, limit) }
            }).map { it.get() }
            assertEquals(5, results.count { it == null })
            assertEquals(11, results.count { it != null })
        } finally {
            executor.shutdownNow()
        }
    }

    private fun ApplicationTestBuilder.configureTestServer() {
        environment { config = MapApplicationConfig(
            "db.url" to requireNotNull(System.getenv("DB_URL")),
            "db.user" to requireNotNull(System.getenv("DB_USER")),
            "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
        ) }
        application { configureDatabase(); configureSerialization(); configureStatusPages(); configureRouting() }
    }
}
