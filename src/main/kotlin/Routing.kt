package com.hse

import com.hse.mail.mailLinkPages
import com.hse.auth.configureAuth
import com.hse.i18n.configureRequestLanguage
import com.hse.analytics.analyticsRoutes
import com.hse.family.familyRoutes
import com.hse.family.configureFamilyInvitationMail
import com.hse.onboarding.onboardingRoutes
import com.hse.profile.profileRoutes
import com.hse.recipes.recipeRoutes
import com.hse.shopping.shoppingRoutes
import com.hse.storage.storageRoutes
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Application.configureRouting() {
    configureRequestLanguage()
    configureAuth()
    val familyMail = configureFamilyInvitationMail()
    routing {
        get("/") {
            call.respondText("Hello, World!")
        }
        get("/json/kotlinx-serialization") {
            call.respond(mapOf("hello" to "world"))
        }
        mailLinkPages()
        onboardingRoutes()
        profileRoutes()
        familyRoutes(mail = familyMail)
        storageRoutes()
        shoppingRoutes()
        recipeRoutes()
        analyticsRoutes()
    }
}
