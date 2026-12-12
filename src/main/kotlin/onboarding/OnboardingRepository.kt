package com.hse.onboarding

import com.hse.database.UsersTable
import com.hse.database.TagsTable
import com.hse.database.UserPreferencesTable
import com.hse.database.UserProfilesTable
import com.hse.database.UserRestrictionsTable
import java.util.UUID
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

class OnboardingRepository {

    fun getState(userId: UUID): OnboardingStateResponse =
        transaction {
            buildState(userId)
        }

    fun completeOnboarding(userId: UUID, request: CompleteOnboardingRequest): SaveOnboardingResult =
        transaction {
            val user = UsersTable.selectAll().where { UsersTable.id eq userId }.forUpdate().firstOrNull()
            if (user == null || user[UsersTable.deactivatedAt] != null) return@transaction SaveOnboardingResult.AccountUnavailable
            val likedCodes = request.likedTagIds.normalized()
            val restrictedCodes = request.restrictedTagIds.normalized()
            val requestedCodes = (likedCodes + restrictedCodes).toSet()
            val tagsByCode = findGlobalTagsByCode(requestedCodes)

            val unknownCodes = requestedCodes - tagsByCode.keys
            if (unknownCodes.isNotEmpty()) {
                return@transaction SaveOnboardingResult.UnknownTags(unknownCodes.sorted())
            }

            upsertProfile(userId, request.filterMode.ifBlank { DEFAULT_FILTER_MODE })
            replaceLikedTags(userId, likedCodes.mapNotNull(tagsByCode::get))
            replaceRestrictedTags(userId, restrictedCodes.mapNotNull(tagsByCode::get))

            SaveOnboardingResult.Saved(buildState(userId))
        }

    private fun buildState(userId: UUID): OnboardingStateResponse {
        val profile = UserProfilesTable
            .selectAll()
            .where { UserProfilesTable.userId eq userId }
            .firstOrNull()

        return OnboardingStateResponse(
            completedOnboarding = profile?.get(UserProfilesTable.completedOnboarding) ?: false,
            likedTagIds = getLikedTagCodes(userId),
            restrictedTagIds = getRestrictedTagCodes(userId),
            filterMode = profile?.get(UserProfilesTable.filterMode) ?: DEFAULT_FILTER_MODE,
        )
    }

    private fun getLikedTagCodes(userId: UUID): List<String> =
        getTagCodes(
            UserPreferencesTable
                .selectAll()
                .where { UserPreferencesTable.userId eq userId }
                .map { it[UserPreferencesTable.tagId] }
        )

    private fun getRestrictedTagCodes(userId: UUID): List<String> =
        getTagCodes(
            UserRestrictionsTable
                .selectAll()
                .where { UserRestrictionsTable.userId eq userId }
                .map { it[UserRestrictionsTable.tagId] }
        )

    private fun getTagCodes(tagIds: List<UUID>): List<String> {
        if (tagIds.isEmpty()) return emptyList()
        return TagsTable
            .selectAll()
            .where { TagsTable.id inList tagIds }
            .map { it[TagsTable.code] }
            .sorted()
    }

    private fun findGlobalTagsByCode(codes: Set<String>): Map<String, UUID> {
        if (codes.isEmpty()) return emptyMap()
        return TagsTable
            .selectAll()
            .where { (TagsTable.scope eq "global") and (TagsTable.code inList codes) }
            .associate { it[TagsTable.code] to it[TagsTable.id] }
    }

    private fun upsertProfile(userId: UUID, filterMode: String) {
        val existingProfile = UserProfilesTable
            .selectAll()
            .where { UserProfilesTable.userId eq userId }
            .firstOrNull()

        if (existingProfile == null) {
            UserProfilesTable.insert { row ->
                row[id] = UUID.randomUUID()
                row[UserProfilesTable.userId] = userId
                row[UserProfilesTable.filterMode] = filterMode
                row[completedOnboarding] = true
            }
        } else {
            UserProfilesTable.update({ UserProfilesTable.userId eq userId }) { row ->
                row[UserProfilesTable.filterMode] = filterMode
                row[completedOnboarding] = true
            }
        }
    }

    private fun replaceLikedTags(userId: UUID, tagIds: List<UUID>) {
        UserPreferencesTable.deleteWhere { UserPreferencesTable.userId eq userId }
        tagIds.distinct().forEach { tagId ->
            UserPreferencesTable.insert { row ->
                row[UserPreferencesTable.userId] = userId
                row[UserPreferencesTable.tagId] = tagId
            }
        }
    }

    private fun replaceRestrictedTags(userId: UUID, tagIds: List<UUID>) {
        UserRestrictionsTable.deleteWhere { UserRestrictionsTable.userId eq userId }
        tagIds.distinct().forEach { tagId ->
            UserRestrictionsTable.insert { row ->
                row[UserRestrictionsTable.userId] = userId
                row[UserRestrictionsTable.tagId] = tagId
            }
        }
    }

    private fun List<String>.normalized(): List<String> =
        map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()

    private companion object {
        const val DEFAULT_FILTER_MODE = "warn"
    }
}

sealed interface SaveOnboardingResult {
    data object AccountUnavailable : SaveOnboardingResult
    data class Saved(val state: OnboardingStateResponse) : SaveOnboardingResult
    data class UnknownTags(val tagIds: List<String>) : SaveOnboardingResult
}
