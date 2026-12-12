package com.hse

import com.hse.auth.ApiError
import com.hse.auth.ErrorResponse
import com.hse.i18n.ServiceText
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.*

class MessageContractTest {
    @Test fun `every API error has a unique stable code and a bundled message`() {
        assertEquals(ApiError.entries.size, ApiError.entries.map { it.code }.toSet().size)
        for (error in ApiError.entries) {
            assertTrue(error.code.matches(Regex("[a-z0-9_]+")))
            assertTrue(error.message.isNotBlank())
        }
        val payload = Json.encodeToString(ErrorResponse(ApiError.INVALID_TOKEN))
        assertTrue(payload.contains("\"code\":\"invalid_token\""))
        assertTrue(payload.contains("\"message\":\"Invalid token\""))
    }

    @Test fun `service message placeholders format without losing Unicode or link fragments`() {
        val link = "polochka://auth/reset-password#token=test"
        val mail = ServiceText.text("mail.recovery.body", link)
        assertTrue(mail.contains(link)); assertTrue(mail.contains("Ссылка действует 15 минут"))
        assertFalse(mail.contains("%1\$s"))
        assertEquals("2 шт.", ServiceText.text("amount.pieces", "2"))
    }
}
