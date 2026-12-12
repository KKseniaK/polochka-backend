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
                    migrate("14")
                    statement.executeQuery("SELECT count(*) FROM password_reset_tokens").use { rows ->
                        rows.next()
                        assertEquals(0, rows.getInt(1))
                    }
                    statement.executeQuery("SELECT count(*) FROM auth_sessions WHERE token_hash = repeat('a', 64)").use { rows ->
                        rows.next()
                        assertEquals(1, rows.getInt(1))
                    }
                    migrate("15")
                    statement.executeQuery("SELECT email_verified_at, credential_version FROM app_users WHERE email = 'upgrade@example.com'").use { rows ->
                        assertTrue(rows.next())
                        assertEquals(null, rows.getTimestamp(1))
                        assertEquals(0L, rows.getLong(2))
                    }
                    statement.executeQuery("SELECT count(*) FROM auth_sessions WHERE token_hash = repeat('a', 64)").use { rows ->
                        rows.next(); assertEquals(1, rows.getInt(1))
                    }
                    statement.executeQuery("SELECT count(*) FROM email_verification_tokens").use { rows ->
                        rows.next(); assertEquals(0, rows.getInt(1))
                    }

                    statement.executeUpdate("INSERT INTO email_verification_tokens (token_hash, user_id, email, credential_version, created_at, expires_at) SELECT repeat('b',64), id, email, 0, now(), now()+interval '1 hour' FROM app_users WHERE email='upgrade@example.com'")
                    migrate("16")
                    statement.executeQuery("SELECT target_email FROM email_verification_tokens WHERE token_hash=repeat('b',64)").use { rows ->
                        assertTrue(rows.next()); assertEquals(null, rows.getString(1))
                    }
                    statement.executeUpdate("INSERT INTO families (id,name) VALUES ('11111111-1111-1111-1111-111111111111','Upgrade')")
                    statement.executeUpdate("INSERT INTO invitations (family_id,email_invited,token) VALUES ('11111111-1111-1111-1111-111111111111','upgrade@example.com','old-development-link')")
                    migrate("17")
                    statement.executeQuery("SELECT status FROM invitations WHERE token='old-development-link'").use { rows ->
                        assertTrue(rows.next()); assertEquals("cancelled", rows.getString(1))
                    }
                    statement.executeQuery("SELECT count(*) FROM auth_sessions WHERE token_hash=repeat('a',64)").use { rows ->
                        rows.next(); assertEquals(1, rows.getInt(1))
                    }

                    statement.executeUpdate("INSERT INTO memberships (user_id,family_id,role,joined_at) SELECT id,'11111111-1111-1111-1111-111111111111','owner','2020-01-01T00:00:00Z' FROM app_users WHERE email='upgrade@example.com'")
                    migrate("18")
                    statement.executeQuery("SELECT u.deactivated_at,m.joined_at,m.role FROM app_users u JOIN memberships m ON m.user_id=u.id WHERE u.email='upgrade@example.com'").use { rows ->
                        assertTrue(rows.next()); assertEquals(null, rows.getTimestamp(1))
                        assertEquals(java.time.Instant.parse("2020-01-01T00:00:00Z"), rows.getTimestamp(2).toInstant())
                        assertEquals("owner", rows.getString(3))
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
