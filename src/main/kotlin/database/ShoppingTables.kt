package com.hse.database

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestamp

object ShoppingItemsTable : Table("shopping_items") {
    val id = uuid("id")
    val publicId = integer("public_id")
    val familyId = uuid("family_id").references(FamiliesTable.id)
    val createdByUserId = uuid("created_by_user_id").references(UsersTable.id)
    val title = text("title")
    val status = text("status")
    val boughtByUserId = uuid("bought_by_user_id").references(UsersTable.id).nullable()
    val deletedByUserId = uuid("deleted_by_user_id").references(UsersTable.id).nullable()
    val version = integer("version")
    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")

    override val primaryKey = PrimaryKey(id)
}

object ShoppingHistoryTable : Table("shopping_history") {
    val id = uuid("id")
    val publicId = integer("public_id")
    val familyId = uuid("family_id").references(FamiliesTable.id)
    val shoppingItemId = uuid("shopping_item_id").references(ShoppingItemsTable.id).nullable()
    val title = text("title")
    val eventType = text("event_type")
    val reason = text("reason")
    val actorUserId = uuid("actor_user_id").references(UsersTable.id)
    val createdByUserId = uuid("created_by_user_id").references(UsersTable.id).nullable()
    val happenedAt = timestamp("happened_at")

    override val primaryKey = PrimaryKey(id)
}
