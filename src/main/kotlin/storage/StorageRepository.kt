package com.hse.storage

import com.hse.i18n.ServiceText
import com.hse.database.CatalogItemTagsTable
import com.hse.database.CatalogItemsTable
import com.hse.database.MeasurementUnitsTable
import com.hse.database.MembershipsTable
import com.hse.database.NameItemTagsTable
import com.hse.database.NameItemsTable
import com.hse.database.StockEventsTable
import com.hse.database.StockItemsTable
import com.hse.database.TagsTable
import com.hse.database.UsersTable
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.like
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

class StorageRepository {

    fun getProducts(userId: UUID): List<StorageProductResponse> =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction emptyList()
            StockItemsTable
                .selectAll()
                .where { StockItemsTable.familyId eq familyId }
                .orderBy(StockItemsTable.createdAt)
                .map(::toProductResponse)
        }

    fun searchCatalog(userId: UUID, query: String): List<CatalogSuggestionResponse> =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction emptyList()
            val cleanQuery = query.trim().lowercase()
            if (cleanQuery.length < 2) return@transaction emptyList()

            val globalSuggestions = CatalogItemsTable
                .selectAll()
                .where { CatalogItemsTable.normalizedName like "%$cleanQuery%" }
                .limit(10)
                .map {
                    CatalogSuggestionResponse(
                        id = it[CatalogItemsTable.id].toString(),
                        name = it[CatalogItemsTable.name],
                        tagIds = getCatalogTagCodes(it[CatalogItemsTable.id]),
                        imageKey = it[CatalogItemsTable.imageKey],
                        source = "global",
                    )
                }

            val familySuggestions = NameItemsTable
                .selectAll()
                .where { NameItemsTable.familyId eq familyId }
                .filter { it[NameItemsTable.name].lowercase().contains(cleanQuery) }
                .take(10)
                .map {
                    CatalogSuggestionResponse(
                        id = it[NameItemsTable.id].toString(),
                        name = it[NameItemsTable.name],
                        tagIds = getNameItemTagCodes(it[NameItemsTable.id]),
                        imageKey = getNameItemTagCodes(it[NameItemsTable.id]).firstOrNull(),
                        source = "family",
                    )
                }

            (familySuggestions + globalSuggestions)
                .distinctBy { it.name.lowercase() }
                .take(10)
        }

    fun addProduct(userId: UUID, request: CreateStorageProductRequest): StorageProductResponse? =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction null
            val unitId = findUnitId("pcs") ?: return@transaction null
            val cleanName = request.name.trim()
            if (cleanName.isBlank()) return@transaction null

            val tagIds = findGlobalTagIds(request.tagIds)
            val nameItemId = findOrCreateNameItem(familyId, cleanName, tagIds)
            val quantity = parseAmount(request.amount)
            val stockItemId = UUID.randomUUID()
            val expiresAt = request.expirationAtMillis?.let(Instant::ofEpochMilli)

            StockItemsTable.insert { row ->
                row[id] = stockItemId
                row[StockItemsTable.familyId] = familyId
                row[StockItemsTable.nameItemId] = nameItemId
                row[StockItemsTable.quantity] = quantity
                row[StockItemsTable.canonicalUnitId] = unitId
                row[StockItemsTable.inputQuantity] = quantity
                row[StockItemsTable.inputUnitId] = unitId
                row[StockItemsTable.expirationDate] = expiresAt
                row[StockItemsTable.status] = "active"
            }
            StockEventsTable.insert { row ->
                row[id] = UUID.randomUUID()
                row[StockEventsTable.stockItemId] = stockItemId
                row[StockEventsTable.eventType] = "created"
                row[StockEventsTable.deltaQuantity] = quantity
                row[StockEventsTable.reason] = "created"
            }

            val publicId = StockItemsTable
                .selectAll()
                .where { StockItemsTable.id eq stockItemId }
                .first()[StockItemsTable.publicId]
            toProductResponse(
                StockItemsTable.selectAll().where { StockItemsTable.publicId eq publicId }.first()
            )
        }

    fun writeOffProduct(userId: UUID, productId: Int, reason: String): StorageEventResponse? =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction null
            val stockItem = StockItemsTable
                .selectAll()
                .where { (StockItemsTable.publicId eq productId) and (StockItemsTable.familyId eq familyId) }
                .forUpdate()
                .firstOrNull()
                ?: return@transaction null

            if (stockItem[StockItemsTable.status] != "active") return@transaction null

            val status = if (reason == "spoiled") "discarded" else "consumed"
            val eventType = if (reason == "spoiled") "discarded" else "used"
            StockItemsTable.update({ (StockItemsTable.id eq stockItem[StockItemsTable.id]) and (StockItemsTable.familyId eq familyId) }) { row ->
                row[StockItemsTable.status] = status
            }

            val now = Instant.now()
            StockEventsTable.insert { row ->
                row[id] = UUID.randomUUID()
                row[StockEventsTable.stockItemId] = stockItem[StockItemsTable.id]
                row[StockEventsTable.eventType] = eventType
                row[StockEventsTable.deltaQuantity] = stockItem[StockItemsTable.quantity].negate()
                row[StockEventsTable.reason] = reason
            }

            val name = getNameItemName(stockItem[StockItemsTable.nameItemId])
            StorageEventResponse(
                productId = productId,
                eventType = eventType,
                happenedAtMillis = now.toEpochMilli(),
                reason = reason,
                userId = userId.toString(),
                userName = getUserName(userId),
                productName = name,
                category = getNameItemTagCodes(stockItem[StockItemsTable.nameItemId]).firstOrNull(),
                quantity = stockItem[StockItemsTable.quantity].toInt(),
                estimatedPriceRub = 0,
            )
        }

    private fun toProductResponse(row: org.jetbrains.exposed.sql.ResultRow): StorageProductResponse {
        val nameItemId = row[StockItemsTable.nameItemId]
        val tagIds = getNameItemTagCodes(nameItemId)
        return StorageProductResponse(
            id = row[StockItemsTable.publicId],
            name = getNameItemName(nameItemId),
            amount = ServiceText.text("amount.pieces", row[StockItemsTable.inputQuantity].stripTrailingZeros().toPlainString()),
            tagIds = tagIds,
            imageKey = tagIds.firstOrNull(),
            addedAtMillis = row[StockItemsTable.createdAt].toEpochMilli(),
            expirationAtMillis = row[StockItemsTable.expirationDate]?.toEpochMilli(),
            isWrittenOff = row[StockItemsTable.status] != "active",
        )
    }

    private fun findFamilyId(userId: UUID): UUID? =
        MembershipsTable.selectAll()
            .where { MembershipsTable.userId eq userId }
            .limit(2).toList().singleOrNull()
            ?.get(MembershipsTable.familyId)

    private fun findUnitId(code: String): UUID? =
        MeasurementUnitsTable.selectAll()
            .where { MeasurementUnitsTable.code eq code }
            .firstOrNull()
            ?.get(MeasurementUnitsTable.id)

    private fun findOrCreateNameItem(familyId: UUID, name: String, tagIds: List<UUID>): UUID {
        val existing = NameItemsTable.selectAll()
            .where { NameItemsTable.familyId eq familyId }
            .firstOrNull { it[NameItemsTable.name].equals(name, ignoreCase = true) }
        if (existing != null) return existing[NameItemsTable.id]

        val id = UUID.randomUUID()
        NameItemsTable.insert { row ->
            row[NameItemsTable.id] = id
            row[NameItemsTable.familyId] = familyId
            row[NameItemsTable.name] = name
        }
        tagIds.forEach { tagId ->
            NameItemTagsTable.insert { row ->
                row[NameItemTagsTable.nameItemId] = id
                row[NameItemTagsTable.tagId] = tagId
            }
        }
        return id
    }

    private fun findGlobalTagIds(codes: List<String>): List<UUID> {
        val normalized = codes.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
        if (normalized.isEmpty()) return emptyList()
        return TagsTable.selectAll()
            .where { (TagsTable.scope eq "global") and (TagsTable.code inList normalized) }
            .map { it[TagsTable.id] }
    }

    private fun getNameItemName(id: UUID): String =
        NameItemsTable.selectAll().where { NameItemsTable.id eq id }.first()[NameItemsTable.name]

    private fun getNameItemTagCodes(nameItemId: UUID): List<String> {
        val tagIds = NameItemTagsTable.selectAll()
            .where { NameItemTagsTable.nameItemId eq nameItemId }
            .map { it[NameItemTagsTable.tagId] }
        return getTagCodes(tagIds)
    }

    private fun getCatalogTagCodes(catalogItemId: UUID): List<String> {
        val tagIds = CatalogItemTagsTable.selectAll()
            .where { CatalogItemTagsTable.catalogItemId eq catalogItemId }
            .map { it[CatalogItemTagsTable.tagId] }
        return getTagCodes(tagIds)
    }

    private fun getTagCodes(tagIds: List<UUID>): List<String> {
        if (tagIds.isEmpty()) return emptyList()
        return TagsTable.selectAll()
            .where { TagsTable.id inList tagIds }
            .map { it[TagsTable.code] }
    }

    private fun getUserName(userId: UUID): String? =
        UsersTable.selectAll()
            .where { UsersTable.id eq userId }
            .firstOrNull()
            ?.let { if (it[UsersTable.deactivatedAt] != null) com.hse.i18n.ServiceText.text("user.deleted") else it[UsersTable.displayName] ?: it[UsersTable.email] }

    private fun parseAmount(amount: String): BigDecimal {
        val raw = NUMBER_PATTERN.find(amount)?.value?.replace(',', '.') ?: "1"
        return raw.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal.ONE
    }

    private companion object {
        val NUMBER_PATTERN = Regex("""\d+([,.]\d+)?""")
    }
}
