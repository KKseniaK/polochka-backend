package com.hse.database

import io.ktor.server.application.Application
import org.jetbrains.exposed.sql.Database

fun Application.configureDatabase() {
    val config = environment.config.config("db")
    Database.connect(
        url = config.property("url").getString(),
        driver = "org.postgresql.Driver",
        user = config.property("user").getString(),
        password = config.property("password").getString(),
    )
}
