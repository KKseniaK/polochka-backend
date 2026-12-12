package com.hse.database

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestamp

object FamilyInviteTokensTable : Table("family_invite_tokens") {
    val tokenHash = varchar("token_hash", 64)
    val inviterId = uuid("inviter_id").references(UsersTable.id)
    val inviterVersion = long("inviter_version")
    val familyId = uuid("family_id").references(FamiliesTable.id)
    val email = text("email")
    val expiresAt = timestamp("expires_at")
    override val primaryKey = PrimaryKey(tokenHash)
}
