package com.hse

import com.hse.mail.ServiceMailSender
import com.hse.mail.sendMailCheck
import jakarta.mail.AuthenticationFailedException
import kotlin.test.*

class MailCheckTest {
    @Test fun `check sends only to the provided service mailbox without recovery secrets`() {
        var called = false
        sendMailCheck("polochka.app@mail.ru", ServiceMailSender { to, subject, body ->
            assertEquals("polochka.app@mail.ru", to)
            assertTrue(subject.contains("Полочка"))
            assertFalse(body.contains("#token="))
            assertFalse(body.contains("https://"))
            called = true
        })
        assertTrue(called)
    }

    @Test fun `invalid address never reaches the sender`() {
        assertFailsWith<IllegalArgumentException> {
            sendMailCheck("not-an-email", ServiceMailSender { _, _, _ -> fail("No mail should be sent") })
        }
    }

    @Test fun `authentication failure is not reported as success`() {
        val failure = AuthenticationFailedException("test-only failure")
        val actual = assertFailsWith<AuthenticationFailedException> {
            sendMailCheck("polochka.app@mail.ru", ServiceMailSender { _, _, _ -> throw failure })
        }
        assertSame(failure, actual)
    }
}
