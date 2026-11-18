package com.hse.database

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestamp

object AuthRateLimitsTable : Table("auth_rate_limits") {
    val bucketHash = varchar("bucket_hash", 64)
    val attempts = integer("attempts")
    val expiresAt = timestamp("expires_at")
    override val primaryKey = PrimaryKey(bucketHash)
}
