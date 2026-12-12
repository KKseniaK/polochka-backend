package com.hse

import com.hse.mail.mailLinkPages
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.*

class MailLinkPagesTest {
    @Test fun `landing pages do not consume links and have no third party or referrer dependencies`() = testApplication {
        application { configureSerialization(); routing { mailLinkPages() } }
        for (path in listOf("/auth/reset-password", "/auth/verify-email", "/auth/change-email", "/family/invite")) {
            val response = client.get(path)
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("no-store", response.headers[HttpHeaders.CacheControl])
            assertEquals("no-referrer", response.headers["Referrer-Policy"])
            assertTrue(response.headers["Content-Security-Policy"]!!.contains("frame-ancestors 'none'"))
            val body = response.bodyAsText()
            assertTrue(body.contains("/mail-links/app.js")); assertFalse(body.contains("https://"))
        }
        assertEquals(HttpStatusCode.OK, client.get("/mail-links/app.js").status)
        assertEquals(HttpStatusCode.OK, client.get("/mail-links/style.css").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/.well-known/assetlinks.json").status)
    }
    @Test fun `app association publishes configured public signing fingerprints`() = testApplication {
        val fingerprint = List(32) { "AB" }.joinToString(":")
        environment { config = MapApplicationConfig("links.androidFingerprints" to fingerprint) }
        application { configureSerialization(); routing { mailLinkPages() } }
        val response = client.get("/.well-known/assetlinks.json")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(ContentType.Application.Json, response.contentType()?.withoutParameters())
        val body = response.bodyAsText()
        assertTrue(body.contains("delegate_permission/common.handle_all_urls"))
        assertTrue(body.contains("com.hse.polochka")); assertTrue(body.contains(fingerprint))
    }
}
