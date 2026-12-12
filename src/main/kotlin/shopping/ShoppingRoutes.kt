package com.hse.shopping

import com.hse.security.sessionProtected
import com.hse.auth.ApiError
import com.hse.auth.ErrorResponse
import com.hse.security.sessionUserId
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
    sessionProtected {
        route("/shopping") {
            get("/items") {
                val userId = call.sessionUserId()
                call.respond(repository.getItems(userId))
            }

            post("/items") {
                val userId = call.sessionUserId()
                val item = repository.addItem(userId, call.receive())
                if (item == null) {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.CHECK_ITEM_DATA))
                } else {
                    call.respond(item)
                }
            }

            patch("/items/{itemId}") {
                val userId = call.sessionUserId()
                val itemId = call.parameters["itemId"]?.toIntOrNull()
                if (itemId == null) {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_ITEM_ID))
                    return@patch
                }
                when (val result = repository.updateItem(userId, itemId, call.receive())) {
                    is ShoppingUpdateResult.Success -> call.respond(result.item)
                    is ShoppingUpdateResult.Conflict -> call.respond(HttpStatusCode.Conflict, result.response)
                    ShoppingUpdateResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.ITEM_NOT_FOUND))
                }
            }

            delete("/items/{itemId}") {
                val userId = call.sessionUserId()
                val itemId = call.parameters["itemId"]?.toIntOrNull()
                if (itemId == null) {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_ITEM_ID))
                    return@delete
                }
                when (val result = repository.deleteItem(userId, itemId, call.receive())) {
                    is ShoppingUpdateResult.Success -> call.respond(result.item)
                    is ShoppingUpdateResult.Conflict -> call.respond(HttpStatusCode.Conflict, result.response)
                    ShoppingUpdateResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.ITEM_NOT_FOUND))
                }
            }

            post("/move-to-storage") {
                val userId = call.sessionUserId()
                call.respond(repository.moveToStorage(userId, call.receive()))
            }

            get("/history") {
                val userId = call.sessionUserId()
                call.respond(repository.getHistory(userId))
            }
        }
    }
}
