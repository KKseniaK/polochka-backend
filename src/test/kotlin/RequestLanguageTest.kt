package com.hse

import com.hse.i18n.RequestLanguage
import com.hse.i18n.ServiceText
import com.hse.i18n.configureRequestLanguage
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.test.*

class RequestLanguageTest {
    @Test fun `language negotiation handles supported variants weights and malformed headers`() {
        for ((header, expected) in listOf(
            null to "ru", "fr-FR" to "ru", "en-US,en;q=0.9" to "en",
            "en;q=0,ru;q=0.8" to "ru", "ru;q=0.2,en;q=0.9" to "en", "not a header" to "ru",
        )) assertEquals(expected, RequestLanguage.fromHeader(header))
    }

    @Test fun `concurrent request languages survive dispatcher changes without leaking`() = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            configureRequestLanguage()
            routing { get("/copy") {
                val text = withContext(Dispatchers.Default) { delay(5); ServiceText.text("metric.saved") }
                call.respondText(text)
            } }
        }
        coroutineScope {
            (1..40).map { index -> async {
                val language = if (index % 2 == 0) "en" else "ru"
                val response = client.get("/copy") { header("Accept-Language", language) }
                assertEquals(language, response.headers["Content-Language"])
                assertTrue(response.headers["Vary"].orEmpty().contains("Accept-Language"))
                assertEquals(if (language == "en") "Saved" else "Спасено", response.bodyAsText())
            } }.awaitAll()
        }
        assertEquals("ru", RequestLanguage.current)
    }

    @Test fun `English service bundle covers every Russian key`() {
        fun read(language: String) = Properties().apply {
            RequestLanguageTest::class.java.getResourceAsStream("/i18n/content_$language.properties")!!.reader(Charsets.UTF_8).use { load(it) }
        }
        assertEquals(read("ru").keys, read("en").keys)
        assertTrue(ServiceText.textFor("en", "mail.recovery.body", "test-link").contains("expires in 15 minutes"))
    }
}
