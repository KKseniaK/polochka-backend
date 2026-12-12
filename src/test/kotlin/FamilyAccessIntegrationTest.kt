package com.hse

import com.hse.auth.AuthRepository
import com.hse.auth.CreateUserResult
import com.hse.auth.UserRecord
import com.hse.database.MembershipsTable
import com.hse.database.configureDatabase
import com.hse.family.FamilyRepository
import com.hse.security.PasswordHasher
import com.hse.security.SessionRepository
import com.hse.shopping.CreateShoppingItemRequest
import com.hse.shopping.ShoppingRepository
import com.hse.storage.CreateStorageProductRequest
import com.hse.storage.StorageRepository
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlinx.serialization.json.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.*

class FamilyAccessIntegrationTest {
    @Test
    fun `read endpoints never expose the other family even with supplied family identifiers`() = testApplication {
        configureServer(); startApplication()
        val first = user(); val second = user()
        val token = SessionRepository().createToken(first.id)
        val foreignFamily = FamilyRepository().getFamilyForUser(second.id)!!.id
        val secret = "foreign-${UUID.randomUUID()}"
        val own = "own-${UUID.randomUUID()}"
        val stock = StorageRepository()
        val shopping = ShoppingRepository()
        val product = stock.addProduct(second.id, CreateStorageProductRequest(secret, "2", emptyList(), null))!!
        stock.writeOffProduct(second.id, product.id, "spoiled")
        stock.addProduct(first.id, CreateStorageProductRequest(own, "1", emptyList(), null))!!
        shopping.addItem(first.id, CreateShoppingItemRequest(own))
        val item = shopping.addItem(second.id, CreateShoppingItemRequest(secret))!!
        shopping.updateItem(second.id, item.id, com.hse.shopping.UpdateShoppingItemRequest(true, item.version))
        for (path in listOf("/family", "/storage/products", "/shopping/items", "/shopping/history", "/analytics/summary", "/storage/catalog/search?query=foreign")) {
            val separator = if ('?' in path) '&' else '?'
            val response = client.get("$path${separator}family_id=$foreignFamily&familyId=$foreignFamily&userId=${second.id}") { bearerAuth(token) }
            assertEquals(HttpStatusCode.OK, response.status, path)
            assertFalse(response.bodyAsText().contains(secret), path)
            assertFalse(response.bodyAsText().contains(second.email), path)
            if (path == "/storage/products" || path == "/shopping/items") assertTrue(response.bodyAsText().contains(own))
            if (path == "/analytics/summary") {
                assertEquals(0, Json.parseToJsonElement(response.bodyAsText()).jsonObject["boughtProductsCount"]!!.jsonPrimitive.int)
            }
        }
    }

    @Test
    fun `foreign known item IDs cannot be changed deleted or moved`() = testApplication {
        configureServer(); startApplication()
        val first = user(); val second = user()
        val token = SessionRepository().createToken(first.id)
        val shopping = ShoppingRepository(); val stock = StorageRepository()
        val item = shopping.addItem(second.id, CreateShoppingItemRequest("private purchase"))!!
        val product = stock.addProduct(second.id, CreateStorageProductRequest("private stock", "3", emptyList(), null))!!
        assertEquals(HttpStatusCode.NotFound, client.patch("/shopping/items/${item.id}") {
            bearerAuth(token); json("""{"isChecked":true,"version":${item.version}}""")
        }.status)
        assertEquals(HttpStatusCode.NotFound, client.delete("/shopping/items/${item.id}") {
            bearerAuth(token); json("""{"reason":"bought_to_storage","version":${item.version}}""")
        }.status)
        assertEquals(HttpStatusCode.NotFound, client.post("/storage/products/${product.id}/write-off") {
            bearerAuth(token); json("""{"reason":"spoiled"}""")
        }.status)
        val moved = client.post("/shopping/move-to-storage") { bearerAuth(token); json("""{"itemIds":[${item.id}]}""") }
        assertEquals(HttpStatusCode.OK, moved.status)
        assertEquals("[]", moved.bodyAsText())
        assertEquals(item, shopping.getItems(second.id).single())
        assertFalse(stock.getProducts(second.id).single().isWrittenOff)
        assertTrue(stock.getProducts(first.id).isEmpty())
        assertTrue(shopping.getHistory(first.id).isEmpty())
        assertTrue(shopping.getHistory(second.id).isEmpty())
    }

    @Test
    fun `family roles block member management and owners cannot remove outsiders or themselves`() = testApplication {
        configureServer(); startApplication()
        val owner = user(); val member = user(); val outsider = user()
        join(member, owner)
        val ownerToken = SessionRepository().createToken(owner.id)
        val memberToken = SessionRepository().createToken(member.id)
        assertEquals(HttpStatusCode.Forbidden, client.post("/family/invitations") {
            bearerAuth(memberToken); json("""{"email":"invite@example.com"}""")
        }.status)
        for ((actor, target, expected) in listOf(
            Triple(memberToken, owner.id, HttpStatusCode.Forbidden),
            Triple(ownerToken, owner.id, HttpStatusCode.Forbidden),
            Triple(ownerToken, outsider.id, HttpStatusCode.NotFound),
        )) {
            val response = client.delete("/family/members/$target") { bearerAuth(actor) }
            assertEquals(expected, response.status)
        }
        assertEquals(2, FamilyRepository().getFamilyForUser(owner.id)!!.members.size)
        assertEquals(1, FamilyRepository().getFamilyForUser(outsider.id)!!.members.size)
    }

    @Test
    fun `removed member loses family access immediately while own session remains valid`() = testApplication {
        configureServer(); startApplication()
        val owner = user(); val member = user()
        join(member, owner)
        val token = SessionRepository().createToken(member.id)
        val ownerToken = SessionRepository().createToken(owner.id)
        val family = FamilyRepository().getFamilyForUser(owner.id)!!.id
        val shopping = ShoppingRepository()
        val stock = StorageRepository()
        val item = shopping.addItem(owner.id, CreateShoppingItemRequest("shared"))!!
        val product = stock.addProduct(owner.id, CreateStorageProductRequest("shared", "1", emptyList(), null))!!
        assertTrue(client.get("/shopping/items") { bearerAuth(token) }.bodyAsText().contains("shared"))
        assertEquals(HttpStatusCode.NoContent, client.delete("/family/members/${member.id}") { bearerAuth(ownerToken) }.status)
        assertEquals(HttpStatusCode.OK, client.get("/auth/me") { bearerAuth(token) }.status)
        for (path in listOf("/shopping/items", "/shopping/history", "/storage/products", "/recipes")) {
            val response = client.get(path) { bearerAuth(token) }
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("[]", response.bodyAsText())
        }
        assertEquals(HttpStatusCode.NotFound, client.get("/analytics/summary") { bearerAuth(token) }.status)
        assertEquals(HttpStatusCode.NotFound, client.patch("/shopping/items/${item.id}") {
            bearerAuth(token); json("""{"isChecked":true,"version":1}""")
        }.status)
        assertEquals(HttpStatusCode.NotFound, client.post("/storage/products/${product.id}/write-off") {
            bearerAuth(token); json("""{"reason":"spoiled"}""")
        }.status)
        val newFamily = client.get("/family") { bearerAuth(token) }
        assertNotEquals(family, Json.parseToJsonElement(newFamily.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content)
        assertFalse(client.get("/shopping/items") { bearerAuth(token) }.bodyAsText().contains("shared"))
        assertFalse(stock.getProducts(owner.id).single().isWrittenOff)
    }

    @Test
    fun `ambiguous membership fails closed rather than selecting an arbitrary family`() = testApplication {
        configureServer(); startApplication()
        val first = user(); val second = user()
        val otherFamily = UUID.fromString(FamilyRepository().getFamilyForUser(second.id)!!.id)
        transaction { MembershipsTable.insert {
            it[id] = UUID.randomUUID(); it[userId] = first.id; it[familyId] = otherFamily; it[role] = "member"
        } }
        val token = SessionRepository().createToken(first.id)
        assertEquals(HttpStatusCode.NotFound, client.get("/family") { bearerAuth(token) }.status)
        assertEquals("[]", client.get("/storage/products") { bearerAuth(token) }.bodyAsText())
        assertEquals("[]", client.get("/shopping/items") { bearerAuth(token) }.bodyAsText())
        assertEquals("[]", client.get("/recipes") { bearerAuth(token) }.bodyAsText())
        assertEquals(HttpStatusCode.NotFound, client.get("/analytics/summary") { bearerAuth(token) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post("/family/invitations") {
            bearerAuth(token); json("""{"email":"invite@example.com"}""")
        }.status)
    }

    @Test
    fun `bad resource identifiers do not masquerade as expired sessions`() = testApplication {
        configureServer(); startApplication()
        val token = SessionRepository().createToken(user().id)
        val paths = listOf(
            HttpMethod.Delete to "/family/members/invalid",
            HttpMethod.Patch to "/shopping/items/invalid",
            HttpMethod.Delete to "/shopping/items/invalid",
            HttpMethod.Post to "/storage/products/invalid/write-off",
            HttpMethod.Get to "/recipes/invalid",
            HttpMethod.Post to "/recipes/invalid/missing-to-shopping",
            HttpMethod.Post to "/recipes/invalid/favorite",
        )
        for ((verb, path) in paths) {
            assertEquals(HttpStatusCode.BadRequest, client.request(path) { method = verb; bearerAuth(token) }.status, path)
            assertEquals(HttpStatusCode.Unauthorized, client.request(path) { method = verb }.status, path)
        }
    }

    @Test
    fun `concurrent family reads after removal create only one personal family`() = testApplication {
        configureServer(); startApplication()
        val account = user()
        transaction { MembershipsTable.deleteWhere { userId eq account.id } }
        val executor = Executors.newFixedThreadPool(4)
        try {
            val families = executor.invokeAll((1..8).map {
                Callable { assertNotNull(FamilyRepository().getFamilyForUser(account.id)).id }
            }).map { it.get() }
            assertEquals(1, families.toSet().size)
            assertNotNull(FamilyRepository().getFamilyForUser(account.id))
        } finally { executor.shutdownNow() }
    }

    @Test
    fun `analytics category labels change language while category identity stays the same`() = testApplication {
        configureServer(); startApplication()
        val account = user()
        val token = SessionRepository().createToken(account.id)
        val shopping = ShoppingRepository()
        val item = shopping.addItem(account.id, CreateShoppingItemRequest("Молоко"))!!
        shopping.updateItem(account.id, item.id, com.hse.shopping.UpdateShoppingItemRequest(true, item.version))
        for ((language, title) in listOf("ru" to "Молочка", "en" to "Dairy")) {
            val response = client.get("/analytics/summary") { bearerAuth(token); header("Accept-Language", language) }
            assertEquals(language, response.headers["Content-Language"])
            val insight = Json.parseToJsonElement(response.bodyAsText()).jsonObject["insights"]!!.jsonObject["favoriteCategory"]!!.jsonObject
            assertEquals(title, insight["title"]!!.jsonPrimitive.content)
            assertEquals("milk", insight["iconKey"]!!.jsonPrimitive.content)
        }
    }

    private fun ApplicationTestBuilder.configureServer() {
        environment { config = MapApplicationConfig(
            "db.url" to requireNotNull(System.getenv("DB_URL")),
            "db.user" to requireNotNull(System.getenv("DB_USER")),
            "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
        ) }
        application { configureDatabase(); configureSerialization(); configureStatusPages(); configureRouting() }
    }

    private fun user(): UserRecord = (AuthRepository().createUser(
        "family-${UUID.randomUUID()}@example.com", "Family test", PasswordHasher.hash("family test password"),
    ) as CreateUserResult.Created).user

    private fun join(member: UserRecord, owner: UserRecord) {
        val familyId = UUID.fromString(FamilyRepository().getFamilyForUser(owner.id)!!.id)
        transaction {
            MembershipsTable.deleteWhere { userId eq member.id }
            MembershipsTable.insert {
                it[id] = UUID.randomUUID(); it[userId] = member.id; it[MembershipsTable.familyId] = familyId; it[role] = "member"
            }
        }
    }

    private fun HttpRequestBuilder.json(body: String) { contentType(ContentType.Application.Json); setBody(body) }
}
