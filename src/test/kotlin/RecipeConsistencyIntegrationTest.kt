package com.hse

import com.hse.auth.*
import com.hse.database.*
import com.hse.family.FamilyRepository
import com.hse.recipes.RecipeRepository
import com.hse.security.PasswordHasher
import com.hse.security.SessionRepository
import com.hse.shopping.ShoppingRepository
import com.hse.storage.*
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.*
import java.util.UUID
import java.util.concurrent.*
import kotlinx.serialization.json.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.*

class RecipeConsistencyIntegrationTest {
    @Test fun `concurrent recipe transfers deduplicate shared ingredients within a family`() = testApplication {
        configureServer(); startApplication()
        val first = user(); val second = user(); val outsider = user()
        val family = UUID.fromString(FamilyRepository().getFamilyForUser(first.id)!!.id)
        transaction {
            MembershipsTable.deleteWhere { userId eq second.id }
            MembershipsTable.insert {
                it[id] = UUID.randomUUID(); it[userId] = second.id; it[familyId] = family; it[role] = "member"
            }
        }
        val missing = "missing-${UUID.randomUUID()}"
        val available = "available-${UUID.randomUUID()}"
        val recipeA = recipe(missing, available)
        val recipeB = recipe(missing, available)
        StorageRepository().addProduct(first.id, CreateStorageProductRequest(available, "1", emptyList(), null))!!
        val recipes = RecipeRepository()
        val counts = race(
            { recipes.addMissingToShopping(first.id, recipeA)!!.addedCount },
            { recipes.addMissingToShopping(second.id, recipeB)!!.addedCount },
        )
        assertEquals(1, counts.sum())
        assertEquals(listOf(missing), ShoppingRepository().getItems(first.id).map { it.title })
        assertEquals(0, recipes.addMissingToShopping(first.id, recipeA)!!.addedCount)
        assertTrue(ShoppingRepository().getItems(outsider.id).isEmpty())
        // The same recipe can independently add ingredients for another family.
        assertEquals(2, recipes.addMissingToShopping(outsider.id, recipeA)!!.addedCount)
        assertEquals(2, ShoppingRepository().getItems(outsider.id).size)
    }

    @Test fun `favorite retries are safe and recipe HTTP contract matches the client`() = testApplication {
        configureServer(); startApplication()
        val owner = user(); val other = user()
        val id = recipe("missing-${UUID.randomUUID()}", "available-${UUID.randomUUID()}")
        val recipes = RecipeRepository()
        assertTrue(race(
            { recipes.setFavorite(owner.id, id, true)!!.isFavorite },
            { recipes.setFavorite(owner.id, id, true)!!.isFavorite },
        ).all { it })
        assertFalse(recipes.getRecipe(other.id, id)!!.isFavorite)
        val token = SessionRepository().createToken(owner.id)
        val details = client.get("/recipes/$id") { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, details.status)
        val json = Json.parseToJsonElement(details.bodyAsText()).jsonObject
        assertEquals(id.toString(), json["id"]!!.jsonPrimitive.content)
        assertTrue(json["isFavorite"]!!.jsonPrimitive.boolean)
        assertTrue(json["ingredients"]!!.jsonArray.isNotEmpty())
        assertEquals(HttpStatusCode.OK, client.get("/recipes") { bearerAuth(token) }.status)
        for (value in listOf(false, false, true, true)) {
            val response = client.post("/recipes/$id/favorite") {
                bearerAuth(token); contentType(ContentType.Application.Json)
                setBody("""{"isFavorite":$value}""")
            }
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(value, Json.parseToJsonElement(response.bodyAsText()).jsonObject["isFavorite"]!!.jsonPrimitive.boolean)
        }
        for (count in listOf(2, 0)) {
            val response = client.post("/recipes/$id/missing-to-shopping") { bearerAuth(token) }
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(count, Json.parseToJsonElement(response.bodyAsText()).jsonObject["addedCount"]!!.jsonPrimitive.int)
        }
        assertEquals(HttpStatusCode.NotFound, client.get("/recipes/2147483647") { bearerAuth(token) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/recipes/$id/missing-to-shopping").status)
    }

    private fun ApplicationTestBuilder.configureServer() {
        environment { config = MapApplicationConfig(
            "db.url" to requireNotNull(System.getenv("DB_URL")),
            "db.user" to requireNotNull(System.getenv("DB_USER")),
            "db.password" to requireNotNull(System.getenv("DB_PASSWORD")),
        ) }
        application { configureDatabase(); configureSerialization(); configureStatusPages(); configureRouting() }
    }
    private fun user(): UserRecord {
        val result = (AuthRepository().createUser("recipe-${UUID.randomUUID()}@example.com", "Recipe test", PasswordHasher.hash("recipe test password")) as CreateUserResult.Created).user
        FamilyRepository().getFamilyForUser(result.id)
        return result
    }
    private fun recipe(missing: String, available: String): Int = transaction {
        val recipe = UUID.randomUUID()
        RecipesTable.insert { it[id] = recipe; it[title] = "Recipe consistency $recipe"; it[scope] = "global"; it[isReadonly] = true }
        for ((position, name) in listOf(missing, missing, available, "optional", "pantry").withIndex()) {
            val catalog = CatalogItemsTable.selectAll().where { CatalogItemsTable.normalizedName eq name }.firstOrNull()?.get(CatalogItemsTable.id)
                ?: UUID.randomUUID().also { key -> CatalogItemsTable.insert { it[id] = key; it[CatalogItemsTable.name] = name; it[normalizedName] = name } }
            RecipeIngredientsTable.insert {
                it[id] = UUID.randomUUID(); it[recipeId] = recipe; it[catalogItemId] = catalog
                it[ingredientKind] = if (name == "pantry") "pantry" else "product"
                it[isRequiredForAvailability] = name != "optional" && name != "pantry"
                it[RecipeIngredientsTable.position] = position
            }
        }
        RecipesTable.selectAll().where { RecipesTable.id eq recipe }.single()[RecipesTable.publicId]
    }
    private fun <T> race(first: () -> T, second: () -> T): List<T> {
        val executor = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2); val start = CountDownLatch(1)
        try {
            val futures = listOf(first, second).map { operation -> executor.submit(Callable {
                ready.countDown(); check(start.await(10, TimeUnit.SECONDS)); operation()
            }) }
            check(ready.await(10, TimeUnit.SECONDS)); start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally { executor.shutdownNow() }
    }
}
