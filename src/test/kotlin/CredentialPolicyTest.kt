package com.hse

import com.hse.auth.CredentialPolicy
import com.hse.security.PasswordHasher
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class CredentialPolicyTest {
    @Test
    fun `email normalization is locale independent and rejects malformed addresses`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("info+tag@example.com", CredentialPolicy.normalizeEmail(" INFO+tag@EXAMPLE.COM "))
            assertTrue(CredentialPolicy.isValidEmail("a+b@sub.example.com"))
            for (email in listOf("a@localhost", "a@@example.com", "a..b@example.com", ".a@example.com", "a@-bad.com", "a@bad-.com", "a b@example.com", "а@example.com", "a".repeat(65) + "@example.com")) {
                assertFalse(CredentialPolicy.isValidEmail(email), email)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `new passwords permit phrases but respect UTF8 byte limits and codepoint lengths`() {
        assertTrue(CredentialPolicy.isValidNewPassword("a phrase with spaces"))
        assertFalse(CredentialPolicy.isValidNewPassword("a".repeat(14)))
        assertTrue(CredentialPolicy.isValidNewPassword("a".repeat(72)))
        assertFalse(CredentialPolicy.isValidNewPassword("a".repeat(73)))
        assertTrue(CredentialPolicy.isValidNewPassword("я".repeat(36)))
        assertFalse(CredentialPolicy.isValidNewPassword("я".repeat(37)))
        assertFalse(CredentialPolicy.isValidNewPassword("😀".repeat(14)))
        assertTrue(CredentialPolicy.isValidNewPassword("😀".repeat(18)))
        assertFalse(CredentialPolicy.isValidNewPassword("😀".repeat(19)))
        assertFalse(CredentialPolicy.isValidNewPassword(" ".repeat(20)))
        assertFalse(CredentialPolicy.isValidNewPassword("long password\u0000here"))
        assertFalse(CredentialPolicy.isValidNewPassword("a".repeat(16) + '\uD800'))
    }

    @Test
    fun `legacy short passwords still verify and oversized passwords never truncate`() {
        val old = PasswordHasher.hash("old123")
        assertTrue(PasswordHasher.matches("old123", old))
        val maximum = "a".repeat(72)
        val hash = PasswordHasher.hash(maximum)
        assertTrue(PasswordHasher.matches(maximum, hash))
        assertFalse(PasswordHasher.matches(maximum + "different suffix", hash))
        assertFailsWith<IllegalArgumentException> { PasswordHasher.hash(maximum + "x") }
    }

    @Test
    fun `display names are bounded and cannot contain control characters`() {
        assertTrue(CredentialPolicy.isValidDisplayName("Аня"))
        assertFalse(CredentialPolicy.isValidDisplayName(" "))
        assertFalse(CredentialPolicy.isValidDisplayName("a".repeat(81)))
        assertFalse(CredentialPolicy.isValidDisplayName("Name\nOther"))
    }
}
