package com.hse.auth

import java.util.Locale

object CredentialPolicy {
    const val MIN_PASSWORD_CHARACTERS = 15
    const val MAX_PASSWORD_BYTES = 72
    const val MAX_DISPLAY_NAME_CHARACTERS = 80

    fun normalizeEmail(email: String): String = email.trim().lowercase(Locale.ROOT)

    // Deliberately supports ordinary unquoted ASCII addresses, including plus tags.
    // International domains can be supplied in their punycode representation.
    fun isValidEmail(email: String): Boolean {
        if (email.length !in 3..254 || email.count { it == '@' } != 1) return false
        val (local, domain) = email.split('@')
        if (local.length !in 1..64 || local.startsWith('.') || local.endsWith('.') || ".." in local) return false
        if (local.any { it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' && it !in LOCAL_PUNCTUATION }) return false
        val labels = domain.split('.')
        return labels.size >= 2 && labels.last().length >= 2 && labels.all { DOMAIN_LABEL.matches(it) }
    }

    fun isSupportedPassword(password: String): Boolean =
        password.isNotEmpty() && '\u0000' !in password &&
            password.toByteArray(Charsets.UTF_8).size <= MAX_PASSWORD_BYTES &&
            hasValidSurrogates(password)

    fun isValidNewPassword(password: String): Boolean =
        isSupportedPassword(password) &&
            password.codePointCount(0, password.length) >= MIN_PASSWORD_CHARACTERS &&
            password.any { !it.isWhitespace() }

    fun isValidDisplayName(name: String): Boolean =
        name.isNotBlank() && name.codePointCount(0, name.length) <= MAX_DISPLAY_NAME_CHARACTERS &&
            name.none { it.isISOControl() } && hasValidSurrogates(name)

    private fun hasValidSurrogates(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val character = value[index++]
            if (Character.isHighSurrogate(character)) {
                if (index == value.length || !Character.isLowSurrogate(value[index++])) return false
            } else if (Character.isLowSurrogate(character)) return false
        }
        return true
    }

    private const val LOCAL_PUNCTUATION = ".!#$%&'*+/=?^_`{|}~-"
    private val DOMAIN_LABEL = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")
}
