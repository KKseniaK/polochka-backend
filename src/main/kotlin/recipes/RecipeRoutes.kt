package com.hse.recipes

import com.hse.auth.ApiError
import com.hse.auth.ErrorResponse
import com.hse.security.authenticatedUserId
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.request.receive
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.recipeRoutes(repository: RecipeRepository = RecipeRepository()) {
    route("/recipes") {
        get {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@get
            }
            call.respond(repository.getRecipes(userId))
        }

        get("/{recipeId}") {
            val userId = call.authenticatedUserId()
            val recipeId = call.parameters["recipeId"]?.toIntOrNull()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@get
            }
            if (recipeId == null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_RECIPE_ID))
                return@get
            }
            val recipe = repository.getRecipe(userId, recipeId)
            if (recipe == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.RECIPE_NOT_FOUND))
            } else {
                call.respond(recipe)
            }
        }

        post("/{recipeId}/missing-to-shopping") {
            val userId = call.authenticatedUserId()
            val recipeId = call.parameters["recipeId"]?.toIntOrNull()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@post
            }
            if (recipeId == null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_RECIPE_ID))
                return@post
            }
            val response = repository.addMissingToShopping(userId, recipeId)
            if (response == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.RECIPE_NOT_FOUND))
            } else {
                call.respond(response)
            }
        }

        post("/{recipeId}/favorite") {
            val userId = call.authenticatedUserId()
            val recipeId = call.parameters["recipeId"]?.toIntOrNull()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse(ApiError.INVALID_TOKEN))
                return@post
            }
            if (recipeId == null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(ApiError.INVALID_RECIPE_ID))
                return@post
            }

            val recipe = repository.setFavorite(userId, recipeId, call.receive<FavoriteRecipeRequest>().isFavorite)
            if (recipe == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse(ApiError.RECIPE_NOT_FOUND))
            } else {
                call.respond(recipe)
            }
        }
    }
}
