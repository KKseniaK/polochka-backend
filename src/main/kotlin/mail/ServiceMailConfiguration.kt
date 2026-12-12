package com.hse.mail

import com.hse.auth.CredentialPolicy
import io.ktor.server.application.Application
import java.net.URI
import java.nio.file.Path

internal fun validateServiceMailLink(mode: String, link: String, developmentLink: String) {
    val uri = URI(link)
    require((mode == "local" && link == developmentLink) ||
        (uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null)) {
        "Service mail requires a configured HTTPS link; local mode also supports its development app link"
    }
}

internal fun Application.configureServiceMailSender(): ServiceMailSender? {
    fun setting(name: String, fallback: String = "") = environment.config.propertyOrNull(name)?.getString() ?: fallback
    val mode = setting("mail.mode", "disabled")
    require(mode in setOf("disabled", "local", "smtp")) { "Invalid mail mode" }
    if (mode == "disabled") return null
    val from = setting("mail.from", "no-reply@polochka.local")
    require(CredentialPolicy.isValidEmail(from)) { "Invalid mail sender address" }
    if (mode == "local") return LocalServiceMailSender(Path.of(setting("mail.localDirectory", ".local-mail")), from)
    val username = setting("mail.smtp.username")
    val password = setting("mail.smtp.password")
    require(username.isNotBlank() && password.isNotBlank()) { "SMTP credentials are required" }
    return SmtpServiceMailSender(from, setting("mail.smtp.host"), setting("mail.smtp.port", "465").toInt(),
        username, password, setting("mail.smtp.security", "ssl"))
}
