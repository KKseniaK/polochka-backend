package com.hse.shopping

import com.hse.database.CatalogItemTagsTable
import com.hse.database.CatalogItemsTable
import com.hse.database.MembershipsTable
import com.hse.database.ShoppingHistoryTable
import com.hse.database.ShoppingItemsTable
import com.hse.database.TagsTable
import com.hse.database.UsersTable
import com.hse.storage.CreateStorageProductRequest
import com.hse.storage.StorageRepository
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

class ShoppingRepository(
    private val storageRepository: StorageRepository = StorageRepository(),
) {

    fun getItems(userId: UUID): List<ShoppingItemResponse> =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction emptyList()
            ShoppingItemsTable
                .selectAll()
                .where {
                    (ShoppingItemsTable.familyId eq familyId) and
                        (ShoppingItemsTable.status inList listOf(STATUS_ACTIVE, STATUS_BOUGHT))
                }
                .orderBy(ShoppingItemsTable.createdAt)
                .map { it.toResponse(userId) }
        }

    fun addItem(userId: UUID, request: CreateShoppingItemRequest): ShoppingItemResponse? =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction null
            val title = request.title.trim()
            if (title.isBlank()) return@transaction null

            val id = UUID.randomUUID()
            ShoppingItemsTable.insert { row ->
                row[ShoppingItemsTable.id] = id
                row[ShoppingItemsTable.familyId] = familyId
                row[ShoppingItemsTable.createdByUserId] = userId
                row[ShoppingItemsTable.title] = title
                row[ShoppingItemsTable.status] = STATUS_ACTIVE
                row[ShoppingItemsTable.boughtByUserId] = null
                row[ShoppingItemsTable.deletedByUserId] = null
                row[ShoppingItemsTable.version] = 1
            }

            ShoppingItemsTable.selectAll()
                .where { ShoppingItemsTable.id eq id }
                .first()
                .toResponse(userId)
        }

    fun updateItem(userId: UUID, publicId: Int, request: UpdateShoppingItemRequest): ShoppingUpdateResult =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction ShoppingUpdateResult.NotFound
            val item = findFamilyItem(familyId, publicId) ?: return@transaction ShoppingUpdateResult.NotFound
            conflictFor(userId, item, request.version, request.isChecked)?.let {
                return@transaction ShoppingUpdateResult.Conflict(it)
            }

            val nextStatus = if (request.isChecked) STATUS_BOUGHT else STATUS_ACTIVE
            ShoppingItemsTable.update({ (ShoppingItemsTable.id eq item[ShoppingItemsTable.id]) and (ShoppingItemsTable.familyId eq familyId) }) { row ->
                row[ShoppingItemsTable.status] = nextStatus
                row[ShoppingItemsTable.boughtByUserId] = if (request.isChecked) userId else null
                row[ShoppingItemsTable.version] = item[ShoppingItemsTable.version] + 1
            }

            if (request.isChecked) {
                insertHistory(familyId, item, userId, EVENT_BOUGHT, REASON_CHECKED)
            }

            val updated = findFamilyItem(familyId, publicId)?.toResponse(userId)
                ?: return@transaction ShoppingUpdateResult.NotFound
            ShoppingUpdateResult.Success(updated)
        }

    fun deleteItem(userId: UUID, publicId: Int, request: DeleteShoppingItemRequest): ShoppingUpdateResult =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction ShoppingUpdateResult.NotFound
            val item = findFamilyItem(familyId, publicId) ?: return@transaction ShoppingUpdateResult.NotFound
            conflictFor(userId, item, request.version)?.let { return@transaction ShoppingUpdateResult.Conflict(it) }

            val reason = request.reason.takeIf { it in setOf(REASON_NOT_NEEDED, REASON_BOUGHT_TO_STORAGE) }
                ?: REASON_NOT_NEEDED
            ShoppingItemsTable.update({ (ShoppingItemsTable.id eq item[ShoppingItemsTable.id]) and (ShoppingItemsTable.familyId eq familyId) }) { row ->
                row[ShoppingItemsTable.status] = STATUS_DELETED
                row[ShoppingItemsTable.deletedByUserId] = userId
                row[ShoppingItemsTable.version] = item[ShoppingItemsTable.version] + 1
            }
            insertHistory(familyId, item, userId, EVENT_DELETED, reason)

            if (reason == REASON_BOUGHT_TO_STORAGE) {
                val parsedProduct = parseCatalogProductFromTitle(item[ShoppingItemsTable.title])
                checkNotNull(storageRepository.addProduct(
                    userId = userId,
                    request = CreateStorageProductRequest(
                        name = parsedProduct.name,
                        amount = parsedProduct.amount,
                        tagIds = findCatalogTagCodes(parsedProduct.name),
                        expirationAtMillis = null,
                    ),
                )) { "Unable to create stock item" }
            }

            ShoppingUpdateResult.Success(requireNotNull(findFamilyItem(familyId, publicId)).toResponse(userId))
        }

    fun moveToStorage(userId: UUID, request: MoveShoppingToStorageRequest): List<ShoppingItemResponse> =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction emptyList()
            request.itemIds.distinct().sorted().mapNotNull { publicId ->
                val item = findFamilyItem(familyId, publicId) ?: return@mapNotNull null
                if (item[ShoppingItemsTable.status] !in setOf(STATUS_ACTIVE, STATUS_BOUGHT)) return@mapNotNull null
                val parsedProduct = parseCatalogProductFromTitle(item[ShoppingItemsTable.title])

                storageRepository.addProduct(
                    userId = userId,
                    request = CreateStorageProductRequest(
                        name = parsedProduct.name,
                        amount = parsedProduct.amount,
                        tagIds = findCatalogTagCodes(parsedProduct.name),
                        expirationAtMillis = null,
                    ),
                ) ?: return@mapNotNull null

                ShoppingItemsTable.update({ (ShoppingItemsTable.id eq item[ShoppingItemsTable.id]) and (ShoppingItemsTable.familyId eq familyId) }) { row ->
                    row[ShoppingItemsTable.status] = STATUS_MOVED_TO_STORAGE
                    row[ShoppingItemsTable.version] = item[ShoppingItemsTable.version] + 1
                }
                insertHistory(familyId, item, userId, EVENT_MOVED_TO_STORAGE, REASON_BOUGHT_TO_STORAGE)
                requireNotNull(findFamilyItem(familyId, publicId)).toResponse(userId)
            }
        }

    fun getHistory(userId: UUID): List<ShoppingHistoryResponse> =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction emptyList()
            ShoppingHistoryTable.selectAll()
                .where { ShoppingHistoryTable.familyId eq familyId }
                .orderBy(ShoppingHistoryTable.happenedAt)
                .toList()
                .groupBy { DATE_FORMATTER.format(it[ShoppingHistoryTable.happenedAt].atZone(ZoneId.systemDefault())) }
                .entries
                .mapIndexed { index, entry ->
                    ShoppingHistoryResponse(
                        id = index + 1,
                        date = entry.key,
                        items = entry.value.map { it[ShoppingHistoryTable.title] },
                    )
                }
                .reversed()
        }

    private fun findFamilyId(userId: UUID): UUID? =
        MembershipsTable.selectAll()
            .where { MembershipsTable.userId eq userId }
            .limit(2).toList().singleOrNull()
            ?.get(MembershipsTable.familyId)

    private fun findFamilyItem(familyId: UUID, publicId: Int): ResultRow? =
        ShoppingItemsTable.selectAll()
            .where { (ShoppingItemsTable.familyId eq familyId) and (ShoppingItemsTable.publicId eq publicId) }
            .forUpdate()
            .firstOrNull()

    private fun conflictFor(
        userId: UUID,
        item: ResultRow,
        version: Int,
        desiredChecked: Boolean? = null,
    ): ShoppingConflictResponse? {
        // Versions and terminal states apply to authors as well as other family members.
        val state = when {
            item[ShoppingItemsTable.status] == STATUS_DELETED -> "deleted_by_owner"
            item[ShoppingItemsTable.status] == STATUS_MOVED_TO_STORAGE -> "version_changed"
            item[ShoppingItemsTable.version] != version -> "version_changed"
            item[ShoppingItemsTable.createdByUserId] == userId -> null
            desiredChecked == false -> "foreign_uncheck_forbidden"
            item[ShoppingItemsTable.boughtByUserId] == userId && desiredChecked == true -> "bought_by_you"
            item[ShoppingItemsTable.status] == STATUS_BOUGHT && item[ShoppingItemsTable.boughtByUserId] != userId -> "bought_by_owner"
            else -> null
        } ?: return null

        return ShoppingConflictResponse(
            code = state,
            message = state,
            item = item.toResponse(userId),
        )
    }

    private fun ResultRow.toResponse(currentUserId: UUID): ShoppingItemResponse =
        ShoppingItemResponse(
            id = this[ShoppingItemsTable.publicId],
            title = this[ShoppingItemsTable.title],
            isChecked = this[ShoppingItemsTable.status] == STATUS_BOUGHT,
            version = this[ShoppingItemsTable.version],
            createdByUserId = this[ShoppingItemsTable.createdByUserId].toString(),
            createdByUserName = getUserName(this[ShoppingItemsTable.createdByUserId]),
            familyActionState = when {
                this[ShoppingItemsTable.status] == STATUS_DELETED -> "deleted_by_owner"
                this[ShoppingItemsTable.boughtByUserId] == currentUserId -> "bought_by_you"
                this[ShoppingItemsTable.status] == STATUS_BOUGHT -> "bought_by_owner"
                else -> "available"
            },
        )

    private fun insertHistory(familyId: UUID, item: ResultRow, actorUserId: UUID, eventType: String, reason: String) {
        ShoppingHistoryTable.insert { row ->
            row[ShoppingHistoryTable.id] = UUID.randomUUID()
            row[ShoppingHistoryTable.familyId] = familyId
            row[ShoppingHistoryTable.shoppingItemId] = item[ShoppingItemsTable.id]
            row[ShoppingHistoryTable.title] = item[ShoppingItemsTable.title]
            row[ShoppingHistoryTable.eventType] = eventType
            row[ShoppingHistoryTable.reason] = reason
            row[ShoppingHistoryTable.actorUserId] = actorUserId
            row[ShoppingHistoryTable.createdByUserId] = item[ShoppingItemsTable.createdByUserId]
        }
    }

    private fun findCatalogTagCodes(title: String): List<String> {
        val normalized = title.trim().lowercase()
        val catalogItemId = CatalogItemsTable.selectAll()
            .where { CatalogItemsTable.normalizedName eq normalized }
            .firstOrNull()
            ?.get(CatalogItemsTable.id)
            ?: return emptyList()
        val tagIds = CatalogItemTagsTable.selectAll()
            .where { CatalogItemTagsTable.catalogItemId eq catalogItemId }
            .map { it[CatalogItemTagsTable.tagId] }
        if (tagIds.isEmpty()) return emptyList()
        return TagsTable.selectAll()
            .where { TagsTable.id inList tagIds }
            .map { it[TagsTable.code] }
    }

    private fun parseCatalogProductFromTitle(title: String): ParsedShoppingProduct {
        val cleanTitle = title.trim()
        val normalizedTitle = cleanTitle.lowercase()
        val catalogName = CatalogItemsTable
            .selectAll()
            .map { it[CatalogItemsTable.name] }
            .filter { catalogName ->
                val normalizedCatalogName = catalogName.lowercase()
                normalizedTitle == normalizedCatalogName ||
                    normalizedTitle.startsWith("$normalizedCatalogName ")
            }
            .maxByOrNull { it.length }

        if (catalogName == null) {
            return ParsedShoppingProduct(name = cleanTitle, amount = DEFAULT_STORAGE_AMOUNT)
        }

        val amount = cleanTitle
            .drop(catalogName.length)
            .trim()
            .ifBlank { DEFAULT_STORAGE_AMOUNT }

        return ParsedShoppingProduct(name = catalogName, amount = amount)
    }

    private fun getUserName(userId: UUID): String =
        UsersTable.selectAll()
            .where { UsersTable.id eq userId }
            .firstOrNull()
            ?.let { if (it[UsersTable.deactivatedAt] != null) com.hse.i18n.ServiceText.text("user.deleted") else it[UsersTable.displayName] ?: it[UsersTable.email] }
            .orEmpty()

    sealed class ShoppingUpdateResult {
        data class Success(val item: ShoppingItemResponse) : ShoppingUpdateResult()
        data class Conflict(val response: ShoppingConflictResponse) : ShoppingUpdateResult()
        object NotFound : ShoppingUpdateResult()
    }

    private data class ParsedShoppingProduct(
        val name: String,
        val amount: String,
    )

    private companion object {
        const val STATUS_ACTIVE = "active"
        const val STATUS_BOUGHT = "bought"
        const val STATUS_DELETED = "deleted"
        const val STATUS_MOVED_TO_STORAGE = "moved_to_storage"
        const val EVENT_BOUGHT = "bought"
        const val EVENT_DELETED = "deleted"
        const val EVENT_MOVED_TO_STORAGE = "moved_to_storage"
        const val REASON_CHECKED = "checked"
        const val REASON_NOT_NEEDED = "not_needed"
        const val REASON_BOUGHT_TO_STORAGE = "bought_to_storage"
        const val DEFAULT_STORAGE_AMOUNT = "1"
        val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yy")
    }
}
