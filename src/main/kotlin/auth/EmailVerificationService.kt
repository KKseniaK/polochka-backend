package com.hse.auth

import com.hse.i18n.RequestLanguage
import com.hse.i18n.ServiceText
import com.hse.mail.ServiceMailSender
import com.hse.mail.configureServiceMailSender
import com.hse.mail.validateServiceMailLink
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

class EmailVerificationService(
    private val repository: EmailVerificationRepository,
    private val sender: ServiceMailSender?,
    private val linkBase: String,
    private val changeLinkBase: String = "",
    private val onDeliveryFailure: () -> Unit = {},
) : AutoCloseable {
    private class Request(val user: UserRecord?, val language: String, val targetEmail: String? = null, val noticeEmail: String? = null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Request>(100)
    private val closed = AtomicBoolean(false)

    init {
        if (sender != null) scope.launch {
            for (request in queue) {
                var issued: IssuedEmailVerification? = null
                try {
                    if (request.noticeEmail != null) {
                        sender.send(request.noticeEmail, ServiceText.textFor(request.language, "mail.email_changed.subject"),
                            ServiceText.textFor(request.language, "mail.email_changed.body"))
                        continue
                    }
                    repository.cleanupExpired()
                    issued = repository.issue(requireNotNull(request.user), request.targetEmail) ?: continue
                    val changing = request.targetEmail != null
                    val key = if (changing) "mail.email_change" else "mail.verification"
                    val link = if (changing) changeLinkBase else linkBase
                    sender.send(issued.email, ServiceText.textFor(request.language, "$key.subject"),
                        ServiceText.textFor(request.language, "$key.body", "$link#token=${issued.token}"))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    issued?.let { runCatching { repository.discard(it.token) } }
                    onDeliveryFailure()
                }
            }
        }
    }

    fun request(user: UserRecord, language: String = RequestLanguage.current): Boolean =
        sender != null && !closed.get() && queue.trySend(Request(user.copy(passwordHash = ""), language)).isSuccess

    fun confirm(token: String) = repository.consume(token)

    fun requestChange(user: UserRecord, targetEmail: String, language: String = RequestLanguage.current): Boolean =
        sender != null && !closed.get() && changeLinkBase.isNotBlank() &&
            queue.trySend(Request(user.copy(passwordHash = ""), language, targetEmail)).isSuccess

    fun confirmChange(token: String): EmailConfirmationResult {
        val result = repository.consumeResult(token, changingEmail = true)
        if (result is EmailConfirmationResult.Changed && (sender == null ||
            !queue.trySend(Request(null, RequestLanguage.current, noticeEmail = result.oldEmail)).isSuccess)) onDeliveryFailure()
        return result
    }

    override fun close() {
        closed.set(true)
        queue.close()
        scope.cancel()
    }
}

fun Application.configureEmailVerification(): EmailVerificationService {
    val mode = environment.config.propertyOrNull("mail.mode")?.getString() ?: "disabled"
    val link = environment.config.propertyOrNull("auth.emailVerificationLink")?.getString()
        ?.takeIf { it.isNotBlank() } ?: if (mode == "local") "polochka://auth/verify-email" else ""
    if (mode != "disabled") validateServiceMailLink(mode, link, "polochka://auth/verify-email")
    val changeLink = environment.config.propertyOrNull("auth.emailChangeLink")?.getString()?.takeIf { it.isNotBlank() }
        ?: if (mode == "local") "polochka://auth/change-email" else ""
    if (mode != "disabled") validateServiceMailLink(mode, changeLink, "polochka://auth/change-email")
    val service = EmailVerificationService(EmailVerificationRepository(), configureServiceMailSender(), link,
        onDeliveryFailure = { environment.log.error("Email verification mail delivery failed") }, changeLinkBase = changeLink)
    monitor.subscribe(ApplicationStopped) { service.close() }
    return service
}
