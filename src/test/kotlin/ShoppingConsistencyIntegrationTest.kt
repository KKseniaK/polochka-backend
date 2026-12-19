package com.hse

import com.hse.auth.*
import com.hse.database.*
import com.hse.family.FamilyRepository
import com.hse.security.PasswordHasher
import com.hse.shopping.*
import com.hse.shopping.ShoppingRepository.ShoppingUpdateResult
import com.hse.storage.*
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication
import java.util.UUID
import java.util.concurrent.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.*

class ShoppingConsistencyIntegrationTest {
    @Test fun `concurrent moves and writeoffs do not duplicate stock or history`() = testApplication {
        environment { config = MapApplicationConfig(
            "db.url" to requireNotNull(System.getenv("DB_URL")),
            "db.user" to requireNotNull(System.getenv("DB_USER")),
            "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
        ) }
        application { configureDatabase() }; startApplication()
        val user = (AuthRepository().createUser("consistency-${UUID.randomUUID()}@example.com", "Consistency", PasswordHasher.hash("consistency password")) as CreateUserResult.Created).user
        FamilyRepository().getFamilyForUser(user.id)
        val shopping = ShoppingRepository()
        val storage = StorageRepository()
        val first = shopping.addItem(user.id, CreateShoppingItemRequest("Concurrency milk"))!!
        val second = shopping.addItem(user.id, CreateShoppingItemRequest("Concurrency bread"))!!
        val moved = race(
            { shopping.moveToStorage(user.id, MoveShoppingToStorageRequest(listOf(first.id, second.id, first.id))) },
            { shopping.moveToStorage(user.id, MoveShoppingToStorageRequest(listOf(second.id, first.id))) },
        )
        assertEquals(2, moved.sumOf { it.size })
        assertEquals(2, storage.getProducts(user.id).size)
        assertEquals(2, shopping.getHistory(user.id).sumOf { it.items.size })
        assertTrue(shopping.moveToStorage(user.id, MoveShoppingToStorageRequest(listOf(first.id))).isEmpty())
        assertEquals(2, moved.flatten().first().version)
        assertIs<ShoppingUpdateResult.Conflict>(shopping.updateItem(user.id, first.id, UpdateShoppingItemRequest(false, 2)))
        assertIs<ShoppingUpdateResult.Conflict>(shopping.deleteItem(user.id, first.id, DeleteShoppingItemRequest("bought_to_storage", 2)))

        val item = shopping.addItem(user.id, CreateShoppingItemRequest("Versioned milk"))!!
        val updated = race(
            { shopping.updateItem(user.id, item.id, UpdateShoppingItemRequest(true, item.version)) },
            { shopping.deleteItem(user.id, item.id, DeleteShoppingItemRequest("not_needed", item.version)) },
        )
        assertEquals(1, updated.count { it is ShoppingUpdateResult.Success })
        assertEquals(1, updated.count { it is ShoppingUpdateResult.Conflict })
        val latest = updated.filterIsInstance<ShoppingUpdateResult.Success>().single().item
        assertEquals(2, latest.version)
        if (latest.isChecked) assertIs<ShoppingUpdateResult.Success>(shopping.deleteItem(user.id, item.id, DeleteShoppingItemRequest("not_needed", 2)))
        assertIs<ShoppingUpdateResult.Conflict>(shopping.updateItem(user.id, item.id, UpdateShoppingItemRequest(true, 3)))
        assertTrue(shopping.moveToStorage(user.id, MoveShoppingToStorageRequest(listOf(item.id))).isEmpty())

        val transfer = shopping.addItem(user.id, CreateShoppingItemRequest("Transfer milk"))!!
        race(
            { shopping.deleteItem(user.id, transfer.id, DeleteShoppingItemRequest("bought_to_storage", 1)); Unit },
            { shopping.moveToStorage(user.id, MoveShoppingToStorageRequest(listOf(transfer.id))); Unit },
        )
        assertEquals(3, storage.getProducts(user.id).size)

        val stock = storage.getProducts(user.id).first()
        val writtenOff = race(
            { storage.writeOffProduct(user.id, stock.id, "spoiled") },
            { storage.writeOffProduct(user.id, stock.id, "used") },
        )
        assertEquals(1, writtenOff.count { it != null })
        assertNull(storage.writeOffProduct(user.id, stock.id, "spoiled"))
        val negativeEvents = transaction {
            val id = StockItemsTable.selectAll().where { StockItemsTable.publicId eq stock.id }.single()[StockItemsTable.id]
            StockEventsTable.selectAll().where { StockEventsTable.stockItemId eq id }.count { it[StockEventsTable.deltaQuantity].signum() < 0 }
        }
        assertEquals(1, negativeEvents)
    }

    private fun <T> race(first: () -> T, second: () -> T): List<T> {
        val executor = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        try {
            val futures = listOf(first, second).map { operation -> executor.submit(Callable {
                ready.countDown(); check(start.await(10, TimeUnit.SECONDS)); operation()
            }) }
            check(ready.await(10, TimeUnit.SECONDS)); start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally { executor.shutdownNow() }
    }
}
