package com.hse.storage

import com.hse.auth.ErrorResponse
import com.hse.security.authenticatedUserId
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.storageRoutes(repository: StorageRepository = StorageRepository()) {
    route("/storage") {
        get("/products") {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@get
            }
            call.respond(repository.getProducts(userId))
        }

        post("/products") {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@post
            }
            val product = repository.addProduct(userId, call.receive())
            if (product == null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Check product data"))
            } else {
                call.respond(product)
            }
        }

        post("/products/{productId}/write-off") {
            val userId = call.authenticatedUserId()
            val productId = call.parameters["productId"]?.toIntOrNull()
            if (userId == null || productId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@post
            }
            val event = repository.writeOffProduct(userId, productId, call.receive<WriteOffStorageProductRequest>().reason)
            if (event == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Product not found"))
            } else {
                call.respond(event)
            }
        }

        get("/catalog/search") {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@get
            }
            call.respond(repository.searchCatalog(userId, call.request.queryParameters["query"].orEmpty()))
        }
    }
}
