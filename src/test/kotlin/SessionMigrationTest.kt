package com.hse

import java.sql.DriverManager
import java.util.UUID
import org.flywaydb.core.Flyway
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SessionMigrationTest {
    @Test
    fun `session migration preserves users and recipes from version eleven`() {
        val url = requireNotNull(System.getenv("DB_URL"))
        val user = requireNotNull(System.getenv("DB_USER"))
        val password = requireNotNull(System.getenv("DB_PASSWORD"))
        val schema = "session_upgrade_" + UUID.randomUUID().toString().replace("-", "")
        fun migrate(target: String) = Flyway.configure()
            .dataSource(url, user, password)
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .target(target)
            .load()
            .migrate()

        try {
            migrate("11")
            DriverManager.getConnection(url, user, password).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("SET search_path TO $schema, public")
                    statement.executeUpdate(
                        "INSERT INTO app_users (email, password_hash) VALUES ('upgrade@example.com', 'existing-hash')"
                    )
                    val before = statement.executeQuery("SELECT count(*) FROM recipes").use { rows ->
                        rows.next()
                        rows.getLong(1)
                    }
                    migrate("12")
                    statement.executeQuery("SELECT password_hash FROM app_users WHERE email = 'upgrade@example.com'").use { rows ->
                        assertTrue(rows.next())
                        assertEquals("existing-hash", rows.getString(1))
                    }
                    statement.executeQuery("SELECT count(*) FROM recipes").use { rows ->
                        rows.next()
                        assertEquals(before, rows.getLong(1))
                    }
                    statement.executeQuery("SELECT count(*) FROM auth_sessions").use { rows ->
                        rows.next()
                        assertEquals(0, rows.getInt(1))
                    }
                    statement.executeUpdate(
                        "INSERT INTO auth_sessions (token_hash, user_id, created_at, expires_at) " +
                            "SELECT repeat('a', 64), id, now(), now() + interval '1 day' " +
                            "FROM app_users WHERE email = 'upgrade@example.com'"
                    )
                    migrate("13")
                    statement.executeQuery("SELECT count(*) FROM auth_sessions WHERE token_hash = repeat('a', 64)").use { rows ->
                        rows.next()
                        assertEquals(1, rows.getInt(1))
                    }
                    statement.executeQuery("SELECT count(*) FROM auth_rate_limits").use { rows ->
                        rows.next()
                        assertEquals(0, rows.getInt(1))
                    }
                }
            }
        } finally {
            DriverManager.getConnection(url, user, password).use { connection ->
                connection.createStatement().use { it.execute("DROP SCHEMA IF EXISTS $schema CASCADE") }
            }
        }
    }
}
