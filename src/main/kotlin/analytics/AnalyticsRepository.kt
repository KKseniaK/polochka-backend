package com.hse.analytics

import com.hse.database.CatalogItemsTable
import com.hse.database.MembershipsTable
import com.hse.database.NameItemsTable
import com.hse.database.ShoppingHistoryTable
import com.hse.database.StockEventsTable
import com.hse.database.StockItemsTable
import com.hse.database.UsersTable
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

class AnalyticsRepository {

    fun getSummary(userId: UUID, month: String): AnalyticsSummaryResponse? =
        transaction {
            val familyId = findFamilyId(userId) ?: return@transaction null
            val targetMonth = runCatching { YearMonth.parse(month) }.getOrNull() ?: YearMonth.now()

            val shoppingEvents = ShoppingHistoryTable.selectAll()
                .where { ShoppingHistoryTable.familyId eq familyId }
                .filter { it[ShoppingHistoryTable.happenedAt].isInMonth(targetMonth) }

            val stockItems = StockItemsTable.selectAll()
                .where { StockItemsTable.familyId eq familyId }
                .associateBy { it[StockItemsTable.id] }

            val stockEvents = if (stockItems.isEmpty()) {
                emptyList()
            } else {
                StockEventsTable.selectAll()
                    .filter { event ->
                        event[StockEventsTable.stockItemId] in stockItems.keys &&
                            event[StockEventsTable.happenedAt].isInMonth(targetMonth)
                    }
            }

            val boughtEvents = shoppingEvents.filter {
                it[ShoppingHistoryTable.eventType] in setOf(EVENT_BOUGHT, EVENT_MOVED_TO_STORAGE)
            }
            val usedEvents = stockEvents.filter { it[StockEventsTable.eventType] == EVENT_USED }
            val discardedEvents = stockEvents.filter {
                it[StockEventsTable.eventType] == EVENT_DISCARDED ||
                    it[StockEventsTable.reason] == REASON_SPOILED
            }
            val savedEvents = usedEvents.filter { it[StockEventsTable.reason] != REASON_SPOILED }

            val savedCount = savedEvents.count()
            val spoiledCount = discardedEvents.count()
            val eatenCount = usedEvents.count()
            val totalOutcomeCount = (savedCount + spoiledCount + eatenCount).coerceAtLeast(1)

            AnalyticsSummaryResponse(
                month = targetMonth.toString(),
                boughtProductsCount = boughtEvents.size,
                savedMoneyRub = savedCount * DEFAULT_PRODUCT_PRICE_RUB,
                percentChart = listOf(
                    AnalyticsMetricResponse("saved", "Спасено", savedCount.percentOf(totalOutcomeCount)),
                    AnalyticsMetricResponse("spoiled", "Испортилось", spoiledCount.percentOf(totalOutcomeCount)),
                    AnalyticsMetricResponse("eaten", "Съели", eatenCount.percentOf(totalOutcomeCount)),
                ),
                countChart = listOf(
                    AnalyticsMetricResponse("spoiled", "Испортилось", spoiledCount),
                    AnalyticsMetricResponse("eaten", "Съели", eatenCount),
                    AnalyticsMetricResponse("thrownAway", "Выкинули", discardedEvents.count()),
                ),
                insights = AnalyticsInsightsResponse(
                    oftenBought = shoppingEvents
                        .topByTitle()
                        .toProductInsight("чаще всего\nпокупали", fallback = "Пока нет"),
                    favoriteCategory = boughtEvents
                        .map { categoryFor(it[ShoppingHistoryTable.title]) }
                        .topValue()
                        .toCategoryInsight("ваша любимая\nкатегория"),
                    familyFavoriteCategory = boughtEvents
                        .filter { it[ShoppingHistoryTable.actorUserId] != userId }
                        .map { categoryFor(it[ShoppingHistoryTable.title]) }
                        .topValue()
                        .toCategoryInsight("любимая\nкатегория семьи"),
                    oftenSpoiled = discardedEvents
                        .mapNotNull { event -> stockItems[event[StockEventsTable.stockItemId]]?.nameItemName() }
                        .topValue()
                        .toProductInsight("чаще всего\nпортилось", fallback = "Пока нет"),
                    purchaseChampion = boughtEvents.purchaseChampion(userId),
                ),
            )
        }

    private fun findFamilyId(userId: UUID): UUID? =
        MembershipsTable.selectAll()
            .where { MembershipsTable.userId eq userId }
            .firstOrNull()
            ?.get(MembershipsTable.familyId)

    private fun java.time.Instant.isInMonth(month: YearMonth): Boolean =
        YearMonth.from(atZone(ZoneId.systemDefault())) == month

    private fun Int.percentOf(total: Int): Int =
        if (this <= 0) 0 else ((this.toDouble() / total) * 100).toInt()

    private fun List<ResultRow>.topByTitle(): String =
        map { it[ShoppingHistoryTable.title] }.topValue()

    private fun List<String>.topValue(): String =
        groupingBy { it }
            .eachCount()
            .filterKeys { it.isNotBlank() }
            .maxByOrNull { it.value }
            ?.key
            .orEmpty()

    private fun String.toProductInsight(description: String, fallback: String): AnalyticsInsightResponse =
        AnalyticsInsightResponse(
            title = ifBlank { fallback },
            description = description,
            iconKey = iconKeyForTitle(this),
        )

    private fun String.toCategoryInsight(description: String): AnalyticsInsightResponse =
        AnalyticsInsightResponse(
            title = ifBlank { "Пока нет" },
            description = description,
            iconKey = iconKeyForCategory(this),
        )

    private fun List<ResultRow>.purchaseChampion(currentUserId: UUID): AnalyticsChampionResponse {
        val champion = groupBy { it[ShoppingHistoryTable.actorUserId] }
            .maxByOrNull { (_, events) -> events.size }

        val championUserId = champion?.key ?: currentUserId
        return AnalyticsChampionResponse(
            userId = championUserId.toString(),
            displayName = userName(championUserId).ifBlank { "Вы" },
            purchasesCount = champion?.value?.size ?: 0,
        )
    }

    private fun ResultRow.nameItemName(): String? {
        val nameItemId = this[StockItemsTable.nameItemId]
        return NameItemsTable.selectAll()
            .where { NameItemsTable.id eq nameItemId }
            .firstOrNull()
            ?.get(NameItemsTable.name)
    }

    private fun categoryFor(title: String): String {
        val normalized = title.trim().lowercase()
        val imageKey = CatalogItemsTable.selectAll()
            .where { CatalogItemsTable.normalizedName eq normalized }
            .firstOrNull()
            ?.get(CatalogItemsTable.imageKey)
            ?: return "Другое"
        return categoryLabel(imageKey)
    }

    private fun iconKeyForTitle(title: String): String {
        val normalized = title.trim().lowercase()
        return CatalogItemsTable.selectAll()
            .where { CatalogItemsTable.normalizedName eq normalized }
            .firstOrNull()
            ?.get(CatalogItemsTable.imageKey)
            ?: "hot"
    }

    private fun iconKeyForCategory(category: String): String =
        when (category.lowercase()) {
            "молочка" -> "milk"
            "сыры" -> "cheese"
            "крупы" -> "grains"
            else -> "hot"
        }

    private fun categoryLabel(imageKey: String): String =
        when (imageKey) {
            "milk", "sour_milk" -> "Молочка"
            "cheese" -> "Сыры"
            "grains", "pasta", "bakery" -> "Крупы"
            "vegetables", "fruits", "berries", "greens", "mushrooms" -> "Овощи/фрукты"
            "meat", "poultry", "fish", "seafood" -> "Белок"
            else -> "Другое"
        }

    private fun userName(userId: UUID): String =
        UsersTable.selectAll()
            .where { UsersTable.id eq userId }
            .firstOrNull()
            ?.let { it[UsersTable.displayName] ?: it[UsersTable.email].substringBefore("@") }
            .orEmpty()

    private companion object {
        const val EVENT_BOUGHT = "bought"
        const val EVENT_MOVED_TO_STORAGE = "moved_to_storage"
        const val EVENT_USED = "used"
        const val EVENT_DISCARDED = "discarded"
        const val REASON_SPOILED = "spoiled"
        const val DEFAULT_PRODUCT_PRICE_RUB = 120
    }
}
