package com.hse.storage

import com.hse.security.sessionProtected
import com.hse.auth.ApiError
import com.hse.auth.ErrorResponse
import com.hse.security.sessionUserId
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.storageRoutes(repository: StorageRepository = StorageRepository()) {
    sessionProtected {
        route("/storage") {
            get("/products") {
                val userId = call.sessionUserId()
                call.respond(repository.getProducts(userId))
            }

            post("/products") {
                val userId = call.sessionUserId()
                val product = repository.addProduct(userId, call.receive())
                if (product == null) {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.CHECK_PRODUCT_DATA))
                } else {
                    call.respond(product)
                }
            }

            post("/products/{productId}/write-off") {
                val userId = call.sessionUserId()
                val productId = call.parameters["productId"]?.toIntOrNull()
                if (productId == null) {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_PRODUCT_ID))
                    return@post
                }
                val event = repository.writeOffProduct(userId, productId, call.receive<WriteOffStorageProductRequest>().reason)
                if (event == null) {
                    call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.PRODUCT_NOT_FOUND))
                } else {
                    call.respond(event)
                }
            }

            get("/catalog/search") {
                val userId = call.sessionUserId()
                call.respond(repository.searchCatalog(userId, call.request.queryParameters["query"].orEmpty()))
            }
        }
    }
}
