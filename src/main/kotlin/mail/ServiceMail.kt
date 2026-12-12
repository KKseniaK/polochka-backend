package com.hse.mail

import com.hse.i18n.ServiceText
import com.hse.auth.CredentialPolicy
import jakarta.mail.Message
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Properties
import java.util.UUID

fun interface ServiceMailSender {
    fun send(recipient: String, subject: String, body: String)
}

private fun message(from: String, to: String, subject: String, body: String, session: Session): MimeMessage {
    require(CredentialPolicy.isValidEmail(from) && CredentialPolicy.isValidEmail(to))
    return MimeMessage(session).apply {
        setFrom(InternetAddress(from))
        setRecipient(Message.RecipientType.TO, InternetAddress(to))
        setSubject(subject, "UTF-8")
        setText(body, "UTF-8")
        saveChanges()
    }
}

class LocalServiceMailSender(private val directory: Path, private val from: String) : ServiceMailSender {
    override fun send(recipient: String, subject: String, body: String) {
        Files.createDirectories(directory)
        val id = UUID.randomUUID().toString()
        val path = directory.resolve("$id.eml")
        Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use {
            message(from, recipient, subject, body, Session.getInstance(Properties())).writeTo(it)
        }
        Files.writeString(directory.resolve("$id.txt"), ServiceText.text("mail.local.envelope", recipient, subject, body), StandardOpenOption.CREATE_NEW)
    }
}

class SmtpServiceMailSender(
    private val from: String,
    host: String,
    port: Int,
    private val username: String,
    private val password: String,
    security: String,
) : ServiceMailSender {
    init { require(security in setOf("ssl", "starttls") && host.isNotBlank() && port in 1..65535) }
    private val session = Session.getInstance(Properties().apply {
        setProperty("mail.smtp.host", host)
        setProperty("mail.smtp.port", port.toString())
        setProperty("mail.smtp.auth", "true")
        setProperty("mail.smtp.ssl.checkserveridentity", "true")
        setProperty("mail.smtp.connectiontimeout", "5000")
        setProperty("mail.smtp.timeout", "5000")
        setProperty("mail.smtp.writetimeout", "5000")
        if (security == "ssl") setProperty("mail.smtp.ssl.enable", "true") else {
            setProperty("mail.smtp.starttls.enable", "true")
            setProperty("mail.smtp.starttls.required", "true")
        }
    })

    override fun send(recipient: String, subject: String, body: String) {
        val mail = message(from, recipient, subject, body, session)
        session.getTransport("smtp").use { transport ->
            transport.connect(username, password)
            transport.sendMessage(mail, mail.allRecipients)
        }
    }
}
