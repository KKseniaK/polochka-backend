package com.hse.mail

import com.hse.auth.CredentialPolicy
import com.hse.i18n.ServiceText
import jakarta.mail.AuthenticationFailedException
import jakarta.mail.MessagingException
import kotlin.system.exitProcess

/** Sends only to the same service mailbox. Does not start Ktor or touch the database. */
internal fun sendMailCheck(address: String, sender: ServiceMailSender) {
    require(CredentialPolicy.isValidEmail(address)) { "Invalid service mailbox" }
    sender.send(address, ServiceText.textFor("ru", "mail.check.subject"), ServiceText.textFor("ru", "mail.check.body"))
}

fun main() {
    val result = try {
        val address = CredentialPolicy.normalizeEmail(System.getenv("MAIL_CHECK_ADDRESS").orEmpty())
        require(CredentialPolicy.isValidEmail(address))
        val password = requireNotNull(System.getenv("SMTP_PASSWORD")).also { require(it.isNotEmpty()) }
        val sender = SmtpServiceMailSender(address, "smtp.mail.ru", 465, address, password, "ssl")
        sendMailCheck(address, sender)
        println("SMTP_ACCEPTED_TEST_MESSAGE")
        0
    } catch (_: AuthenticationFailedException) {
        System.err.println("SMTP_AUTHENTICATION_FAILED")
        3
    } catch (_: MessagingException) {
        // SMTP exception details can contain recipient or account information.
        System.err.println("SMTP_DELIVERY_NOT_CONFIRMED")
        4
    } catch (_: IllegalArgumentException) {
        System.err.println("MAIL_CHECK_CONFIGURATION_INVALID")
        2
    } catch (_: Exception) {
        System.err.println("MAIL_CHECK_FAILED")
        5
    }
    exitProcess(result)
}
