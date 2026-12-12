package com.hse.database

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestamp

object EmailVerificationTokensTable : Table("email_verification_tokens") {
    val tokenHash = varchar("token_hash", 64)
    val userId = uuid("user_id").references(UsersTable.id).uniqueIndex()
    val email = text("email")
    val targetEmail = text("target_email").nullable()
    val credentialVersion = long("credential_version")
    val createdAt = timestamp("created_at")
    val expiresAt = timestamp("expires_at")
    override val primaryKey = PrimaryKey(tokenHash)
}
