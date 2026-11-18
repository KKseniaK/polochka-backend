package com.hse.database

import io.ktor.server.application.Application
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.sql.Database
import com.hse.security.TokenStorage

fun Application.configureDatabase() {
    val lifetimeDays = environment.config.propertyOrNull("auth.sessionLifetimeDays")?.getString()?.toLong() ?: 30
    TokenStorage.configure(lifetimeDays)
    val config = environment.config.config("db")
    val url = config.property("url").getString()
    val user = config.property("user").getString()
    val password = config.property("password").getString()

    // Flyway applies SQL files from resources/db/migration before Exposed starts using the schema.
    Flyway.configure()
        .dataSource(url, user, password)
        .locations("classpath:db/migration")
        .baselineOnMigrate(true)
        .validateOnMigrate(false)
        .load()
        .migrate()

    Database.connect(
        url = url,
        driver = "org.postgresql.Driver",
        user = user,
        password = password,
    )
}
