package com.hse.database

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestamp

object PasswordResetTokensTable : Table("password_reset_tokens") {
    val tokenHash = varchar("token_hash", 64)
    val userId = uuid("user_id").references(UsersTable.id).uniqueIndex()
    val createdAt = timestamp("created_at")
    val expiresAt = timestamp("expires_at")
    override val primaryKey = PrimaryKey(tokenHash)
}
