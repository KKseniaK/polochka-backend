package com.hse.database

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestamp

object UsersTable : Table("app_users") {
    val id = uuid("id")
    val email = text("email")
    val displayName = text("display_name").nullable()
    val passwordHash = text("password_hash")
    val emailVerifiedAt = timestamp("email_verified_at").nullable()
    val credentialVersion = long("credential_version").default(0)
    val deactivatedAt = timestamp("deactivated_at").nullable()

    override val primaryKey = PrimaryKey(id)
}
