package com.hse

import com.hse.auth.authRoutes
import com.hse.analytics.analyticsRoutes
import com.hse.family.familyRoutes
import com.hse.onboarding.onboardingRoutes
import com.hse.profile.profileRoutes
import com.hse.recipes.recipeRoutes
import com.hse.shopping.shoppingRoutes
import com.hse.storage.storageRoutes
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Application.configureRouting() {
    routing {
        get("/") {
            call.respondText("Hello, World!")
        }
        get("/json/kotlinx-serialization") {
            call.respond(mapOf("hello" to "world"))
        }
        authRoutes()
        onboardingRoutes()
        profileRoutes()
        familyRoutes()
        storageRoutes()
        shoppingRoutes()
        recipeRoutes()
        analyticsRoutes()
    }
}
