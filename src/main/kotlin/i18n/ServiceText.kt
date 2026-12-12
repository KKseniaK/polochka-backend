package com.hse.i18n

import java.util.Locale
import java.util.ResourceBundle

/** Request-scoped service copy; user/catalog content is never translated here. */
object ServiceText {
    fun text(key: String, vararg args: Any): String = textFor(RequestLanguage.current, key, *args)

    fun textFor(language: String, key: String, vararg args: Any): String {
        val locale = Locale.forLanguageTag(if (language == "en") "en" else "ru")
        val bundle = ResourceBundle.getBundle("i18n.content", locale)
        return String.format(locale, bundle.getString(key), *args)
    }
}
