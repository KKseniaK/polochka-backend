package com.hse.security

import org.mindrot.jbcrypt.BCrypt

object PasswordHasher {
    fun hash(password: String): String = BCrypt.hashpw(password, BCrypt.gensalt())

    fun matches(password: String, hash: String): Boolean = BCrypt.checkpw(password, hash)
}
