package com.hse.shopping

import com.hse.auth.ErrorResponse
import com.hse.security.authenticatedUserId
import com.hse.shopping.ShoppingRepository.ShoppingUpdateResult
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.shoppingRoutes(repository: ShoppingRepository = ShoppingRepository()) {
    route("/shopping") {
        get("/items") {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@get
            }
            call.respond(repository.getItems(userId))
        }

        post("/items") {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@post
            }
            val item = repository.addItem(userId, call.receive())
            if (item == null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Check item data"))
            } else {
                call.respond(item)
            }
        }

        patch("/items/{itemId}") {
            val userId = call.authenticatedUserId()
            val itemId = call.parameters["itemId"]?.toIntOrNull()
            if (userId == null || itemId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@patch
            }
            when (val result = repository.updateItem(userId, itemId, call.receive())) {
                is ShoppingUpdateResult.Success -> call.respond(result.item)
                is ShoppingUpdateResult.Conflict -> call.respond(HttpStatusCode.Conflict, result.response)
                ShoppingUpdateResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorResponse("Item not found"))
            }
        }

        delete("/items/{itemId}") {
            val userId = call.authenticatedUserId()
            val itemId = call.parameters["itemId"]?.toIntOrNull()
            if (userId == null || itemId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@delete
            }
            when (val result = repository.deleteItem(userId, itemId, call.receive())) {
                is ShoppingUpdateResult.Success -> call.respond(result.item)
                is ShoppingUpdateResult.Conflict -> call.respond(HttpStatusCode.Conflict, result.response)
                ShoppingUpdateResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorResponse("Item not found"))
            }
        }

        post("/move-to-storage") {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@post
            }
            call.respond(repository.moveToStorage(userId, call.receive()))
        }

        get("/history") {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@get
            }
            call.respond(repository.getHistory(userId))
        }
    }
}
