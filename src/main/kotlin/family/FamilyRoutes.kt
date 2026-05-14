package com.hse.family

import com.hse.auth.ErrorResponse
import com.hse.security.authenticatedUserId
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.util.UUID

fun Route.familyRoutes(repository: FamilyRepository = FamilyRepository()) {
    route("/family") {
        get {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@get
            }

            val family = repository.getFamilyForUser(userId)
            if (family == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Family not found"))
                return@get
            }

            call.respond(family)
        }

        delete("/members/{memberId}") {
            val userId = call.authenticatedUserId()
            val memberId = call.parameters["memberId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            if (userId == null || memberId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@delete
            }

            if (repository.removeMember(userId, memberId)) {
                call.respond(HttpStatusCode.NoContent)
            } else {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Cannot remove member"))
            }
        }

        post("/invitations") {
            val userId = call.authenticatedUserId()
            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid token"))
                return@post
            }

            val request = call.receive<InviteFamilyMemberRequest>()
            val email = request.email.trim()
            if (!email.isValidEmail()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Check email"))
                return@post
            }

            when (val result = repository.inviteMember(userId, email)) {
                is InviteMemberResult.Created -> call.respond(result.response)
                InviteMemberResult.NotAllowed -> call.respond(HttpStatusCode.Forbidden, ErrorResponse("Only owner can invite members"))
                InviteMemberResult.AlreadyInFamily -> call.respond(HttpStatusCode.Conflict, ErrorResponse("User is already in family"))
            }
        }
    }
}

private fun String.isValidEmail(): Boolean =
    contains("@") && substringAfter("@").contains(".") && !contains(" ")
