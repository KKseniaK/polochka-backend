package com.hse.i18n

import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import java.util.Locale
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext

object RequestLanguage {
    private val local = ThreadLocal<String>()
    val current: String get() = local.get() ?: "ru"

    fun fromHeader(header: String?): String = runCatching {
        Locale.LanguageRange.parse(header.orEmpty()).firstNotNullOfOrNull {
            it.range.substringBefore('-').takeIf { code -> it.weight > 0 && code in setOf("ru", "en") }
        }
    }.getOrNull() ?: "ru"

    internal fun element(language: String) = local.asContextElement(language)
}

fun Application.configureRequestLanguage() {
    intercept(ApplicationCallPipeline.Call) {
        val language = RequestLanguage.fromHeader(call.request.headers["Accept-Language"])
        call.response.headers.append("Content-Language", language)
        call.response.headers.append("Vary", "Accept-Language")
        withContext(RequestLanguage.element(language)) { proceed() }
    }
}
