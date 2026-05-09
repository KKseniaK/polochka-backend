package com.hse.database

import org.jetbrains.exposed.sql.Table

object UsersTable : Table("app_users") {
    val id = uuid("id")
    val email = text("email")
    val displayName = text("display_name").nullable()
    val passwordHash = text("password_hash")

    override val primaryKey = PrimaryKey(id)
}
