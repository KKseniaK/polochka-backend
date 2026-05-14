package com.hse.database

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestamp

object MeasurementUnitsTable : Table("measurement_units") {
    val id = uuid("id")
    val code = text("code")
    val dimension = text("dimension")

    override val primaryKey = PrimaryKey(id)
}

object CatalogItemsTable : Table("catalog_items") {
    val id = uuid("id")
    val name = text("name")
    val normalizedName = text("normalized_name")
    val imageKey = text("image_key").nullable()

    override val primaryKey = PrimaryKey(id)
}

object CatalogItemTagsTable : Table("catalog_item_tags") {
    val catalogItemId = uuid("catalog_item_id").references(CatalogItemsTable.id)
    val tagId = uuid("tag_id").references(TagsTable.id)

    override val primaryKey = PrimaryKey(catalogItemId, tagId)
}

object NameItemsTable : Table("name_items") {
    val id = uuid("id")
    val familyId = uuid("family_id").references(FamiliesTable.id)
    val name = text("name")

    override val primaryKey = PrimaryKey(id)
}

object NameItemTagsTable : Table("name_item_tags") {
    val nameItemId = uuid("name_item_id").references(NameItemsTable.id)
    val tagId = uuid("tag_id").references(TagsTable.id)

    override val primaryKey = PrimaryKey(nameItemId, tagId)
}

object StockItemsTable : Table("stock_items") {
    val id = uuid("id")
    val publicId = integer("public_id")
    val familyId = uuid("family_id").references(FamiliesTable.id)
    val nameItemId = uuid("name_item_id").references(NameItemsTable.id)
    val quantity = decimal("quantity", precision = 12, scale = 3)
    val canonicalUnitId = uuid("canonical_unit_id").references(MeasurementUnitsTable.id)
    val inputQuantity = decimal("input_quantity", precision = 12, scale = 3)
    val inputUnitId = uuid("input_unit_id").references(MeasurementUnitsTable.id)
    val expirationDate = timestamp("expiration_date").nullable()
    val createdAt = timestamp("created_at")
    val status = text("status")

    override val primaryKey = PrimaryKey(id)
}

object StockEventsTable : Table("stock_events") {
    val id = uuid("id")
    val stockItemId = uuid("stock_item_id").references(StockItemsTable.id)
    val eventType = text("event_type")
    val deltaQuantity = decimal("delta_quantity", precision = 12, scale = 3)
    val happenedAt = timestamp("happened_at")
    val reason = text("reason").nullable()

    override val primaryKey = PrimaryKey(id)
}
