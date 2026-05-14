package com.hse.database

import org.jetbrains.exposed.sql.Table

object TagsTable : Table("tags") {
    val id = uuid("id")
    val code = text("code")
    val name = text("name")
    val scope = text("scope")

    override val primaryKey = PrimaryKey(id)
}

object UserProfilesTable : Table("user_profiles") {
    val id = uuid("id")
    val userId = uuid("user_id").references(UsersTable.id)
    val filterMode = text("filter_mode")
    val completedOnboarding = bool("completed_onboarding")

    override val primaryKey = PrimaryKey(id)
}

object UserPreferencesTable : Table("user_preferences") {
    val userId = uuid("user_id").references(UsersTable.id)
    val tagId = uuid("tag_id").references(TagsTable.id)

    override val primaryKey = PrimaryKey(userId, tagId)
}

object UserRestrictionsTable : Table("user_restrictions") {
    val userId = uuid("user_id").references(UsersTable.id)
    val tagId = uuid("tag_id").references(TagsTable.id)

    override val primaryKey = PrimaryKey(userId, tagId)
}
