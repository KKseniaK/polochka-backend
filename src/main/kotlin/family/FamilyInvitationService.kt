package com.hse.family

import com.hse.i18n.RequestLanguage
import com.hse.i18n.ServiceText
import com.hse.mail.*
import io.ktor.server.application.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

class FamilyInvitationService(
    private val repository: FamilyInvitationRepository,
    private val sender: ServiceMailSender?,
    private val link: String,
    private val onFailure: () -> Unit = {},
) : AutoCloseable {
    private class Request(val userId: UUID, val version: Long, val email: String, val language: String)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Request>(100)
    init {
        if (sender != null) scope.launch {
            for (request in queue) {
                var issued: IssuedFamilyInvitation? = null
                try {
                    issued = repository.issue(request.userId, request.version, request.email) ?: continue
                    sender.send(issued.email, ServiceText.textFor(request.language, "mail.invitation.subject"),
                        ServiceText.textFor(request.language, "mail.invitation.body", issued.familyName, "$link#token=${issued.token}"))
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    issued?.let { runCatching { repository.discard(it.token) } }
                    onFailure()
                }
            }
        }
    }
    fun request(userId: UUID, version: Long, email: String): Boolean =
        sender != null && queue.trySend(Request(userId, version, email, RequestLanguage.current)).isSuccess
    override fun close() { queue.close(); scope.cancel() }
}

fun Application.configureFamilyInvitationMail(): FamilyInvitationService {
    val mode = environment.config.propertyOrNull("mail.mode")?.getString() ?: "disabled"
    val link = environment.config.propertyOrNull("family.invitationLink")?.getString()?.takeIf { it.isNotBlank() }
        ?: if (mode == "local") "polochka://family/invite" else ""
    if (mode != "disabled") validateServiceMailLink(mode, link, "polochka://family/invite")
    val service = FamilyInvitationService(FamilyInvitationRepository(), configureServiceMailSender(), link) {
        environment.log.error("Family invitation mail delivery failed")
    }
    monitor.subscribe(ApplicationStopped) { service.close() }
    return service
}
