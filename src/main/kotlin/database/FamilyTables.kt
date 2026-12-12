package com.hse.database

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestamp
import org.jetbrains.exposed.sql.javatime.CurrentTimestamp

object FamiliesTable : Table("families") {
    val id = uuid("id")
    val name = text("name")
    val status = text("status")

    override val primaryKey = PrimaryKey(id)
}

object MembershipsTable : Table("memberships") {
    val id = uuid("id")
    val userId = uuid("user_id").references(UsersTable.id)
    val familyId = uuid("family_id").references(FamiliesTable.id)
    val role = text("role")
    val joinedAt = timestamp("joined_at").defaultExpression(CurrentTimestamp)

    override val primaryKey = PrimaryKey(id)
}

object InvitationsTable : Table("invitations") {
    val id = uuid("id")
    val familyId = uuid("family_id").references(FamiliesTable.id)
    val emailInvited = text("email_invited")
    val token = text("token")
    val status = text("status")

    override val primaryKey = PrimaryKey(id)
}
