package com.hse.security

import org.mindrot.jbcrypt.BCrypt
import com.hse.auth.CredentialPolicy

object PasswordHasher {
    fun hash(password: String): String {
        require(CredentialPolicy.isSupportedPassword(password)) { "Unsupported password length or encoding" }
        return BCrypt.hashpw(password, BCrypt.gensalt(10))
    }

    fun matches(password: String, hash: String): Boolean =
        if (!CredentialPolicy.isSupportedPassword(password)) false else try {
            BCrypt.checkpw(password, hash)
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: IndexOutOfBoundsException) {
            false
        }
}
