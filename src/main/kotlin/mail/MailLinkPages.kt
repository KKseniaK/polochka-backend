package com.hse.mail

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable

@Serializable private data class LinkTarget(val namespace: String, val package_name: String, val sha256_cert_fingerprints: List<String>)
@Serializable private data class LinkAssociation(val relation: List<String>, val target: LinkTarget)

/** Browser fallback for same-origin HTTPS deployment; GET never consumes a token. */
fun Route.mailLinkPages() {
    val paths = listOf("/auth/reset-password", "/auth/verify-email", "/auth/change-email", "/family/invite")
    for (path in paths) get(path) {
        call.mailPageHeaders()
        call.respondText(resource("index.html"), ContentType.Text.Html)
    }
    get("/mail-links/app.js") {
        call.mailPageHeaders()
        call.respondText(resource("app.js"), ContentType.Application.JavaScript)
    }
    get("/mail-links/style.css") {
        call.mailPageHeaders()
        call.respondText(resource("style.css"), ContentType.Text.CSS)
    }
    get("/.well-known/assetlinks.json") {
        val values = call.application.environment.config.propertyOrNull("links.androidFingerprints")?.getString().orEmpty()
            .split(',').map(String::trim).filter(String::isNotEmpty)
        if (values.isEmpty()) { call.respond(HttpStatusCode.NotFound); return@get }
        require(values.all { it.matches(Regex("([A-Fa-f0-9]{2}:){31}[A-Fa-f0-9]{2}")) }) { "Invalid Android certificate fingerprints" }
        call.response.headers.append(HttpHeaders.CacheControl, "public, max-age=300")
        call.respond(listOf(LinkAssociation(listOf("delegate_permission/common.handle_all_urls"),
            LinkTarget("android_app", "com.hse.polochka", values))))
    }
}

private fun resource(name: String): String = requireNotNull(object {}.javaClass.getResource("/mail-links/$name"))
    .readText(Charsets.UTF_8)

private fun ApplicationCall.mailPageHeaders() {
    response.headers.append(HttpHeaders.CacheControl, "no-store")
    response.headers.append("Referrer-Policy", "no-referrer")
    response.headers.append("X-Content-Type-Options", "nosniff")
    response.headers.append("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'")
}
