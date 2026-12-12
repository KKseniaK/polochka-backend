package com.hse.auth

import com.hse.i18n.ServiceText
import com.hse.i18n.RequestLanguage
import com.hse.mail.ServiceMailSender
import com.hse.mail.configureServiceMailSender
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

class PasswordRecoveryService(
    private val repository: PasswordRecoveryRepository,
    private val sender: ServiceMailSender?,
    private val linkBase: String,
    private val onDeliveryFailure: () -> Unit = {},
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private class MailRequest(val email: String, val language: String)
    private val queue = Channel<MailRequest>(100)
    private val closed = AtomicBoolean(false)
    val available: Boolean get() = sender != null && !closed.get()

    init {
        if (sender != null) scope.launch {
            for (request in queue) {
                val email = request.email
                var issued: IssuedPasswordReset? = null
                try {
                    repository.cleanupExpired()
                    issued = repository.issue(email) ?: continue
                    sender.send(email, ServiceText.textFor(request.language, "mail.recovery.subject"),
                        ServiceText.textFor(request.language, "mail.recovery.body", "${linkBase}#token=${issued.token}"))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    issued?.let { runCatching { repository.discard(it.token) } }
                    onDeliveryFailure()
                }
            }
        }
    }

    // Both known and unknown addresses enter the same bounded queue. The HTTP handler
    // does not perform a lookup or wait for SMTP, so its reply cannot reveal delivery.
    fun request(email: String, language: String = RequestLanguage.current): Boolean =
        available && queue.trySend(MailRequest(email, if (language == "en") "en" else "ru")).isSuccess

    fun reset(token: String, newPasswordHash: String): Boolean = repository.consume(token, newPasswordHash)

    override fun close() {
        closed.set(true)
        queue.close()
        scope.cancel()
    }
}

fun Application.configurePasswordRecovery(): PasswordRecoveryService {
    fun setting(name: String, fallback: String = "") = environment.config.propertyOrNull(name)?.getString() ?: fallback
    val mode = setting("mail.mode", "disabled")
    require(mode in setOf("disabled", "local", "smtp")) { "Invalid mail mode" }
    val link = setting("auth.passwordResetLink")
    if (mode != "disabled") com.hse.mail.validateServiceMailLink(mode, link, "polochka://auth/reset-password")
    val sender = configureServiceMailSender()
    val recovery = PasswordRecoveryService(PasswordRecoveryRepository(), sender, link) {
        // Never log SMTP exception details: they may contain recipient addresses.
        environment.log.error("Password recovery mail delivery failed")
    }
    monitor.subscribe(ApplicationStopped) { recovery.close() }
    return recovery
}
