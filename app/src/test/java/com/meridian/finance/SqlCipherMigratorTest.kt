package com.meridian.finance

import com.meridian.finance.security.EnvelopeCryptoEngine
import com.meridian.finance.security.SqlCipherMigrator
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SqlCipherMigratorTest {

    @Test
    fun migrationOpenFlags_includeCreateIfNecessary_toPreventAttachCode14() {
        val flags = SqlCipherMigrator.MIGRATION_OPEN_FLAGS
        assertTrue(
            "CREATE_IF_NECESSARY must be set so SQLite ATTACH can create non-existent temp DB files (prevents SQLITE_CANTOPEN code 14)",
            (flags and SQLiteDatabase.CREATE_IF_NECESSARY) != 0
        )
        assertEquals(
            "Migration must open read-write, not read-only",
            0,
            flags and SQLiteDatabase.OPEN_READONLY
        )
    }

    @Test
    fun attachSqlBuilders_escapeQuotesAndMatchSqlCipherSyntax() {
        val dek = ByteArray(32) { (it * 7).toByte() }
        val passphrase = EnvelopeCryptoEngine.toSqlCipherPassphrase(dek)

        val encSql = SqlCipherMigrator.buildAttachEncryptedSql(
            "/data/user/0/com.meridian.finance/databases/meridian_local_eod.db.enc.tmp",
            passphrase
        )
        assertTrue(encSql.startsWith("ATTACH DATABASE '/data/user/0/com.meridian.finance/databases/meridian_local_eod.db.enc.tmp' AS encrypted KEY '"))
        assertTrue(encSql.endsWith("'$passphrase'"))
        assertFalse("Hex passphrase must not contain single quotes", passphrase.contains('\''))

        val escapedSql = SqlCipherMigrator.buildAttachPlaintextSql("/tmp/o'brien/test.db.plain.tmp")
        assertEquals(
            "ATTACH DATABASE '/tmp/o''brien/test.db.plain.tmp' AS plaintext KEY ''",
            escapedSql
        )
    }

    @Test
    fun realSqlCipherCli_roundTripsWalDatabaseWithExactMigratorSql() {
        val sqlCipherAvailable = runCatching {
            val proc = ProcessBuilder("sqlcipher", "--version").redirectErrorStream(true).start()
            proc.waitFor() == 0
        }.getOrDefault(false)
        if (!sqlCipherAvailable) return

        val tempDir = Files.createTempDirectory("meridian_sqlcipher_test").toFile()
        try {
            val plainDb = File(tempDir, "meridian_local_eod.db")
            val encTmp = File(tempDir, "meridian_local_eod.db.enc.tmp")
            val plainTmp = File(tempDir, "meridian_local_eod.db.plain.tmp")
            val dek = EnvelopeCryptoEngine.generateRandomDek()
            val passphrase = EnvelopeCryptoEngine.toSqlCipherPassphrase(dek)

            // 1. Seed a WAL-mode Room-like plaintext database at schema version 3
            runSqlCipher(
                plainDb,
                """
                PRAGMA journal_mode=WAL;
                PRAGMA user_version=3;
                CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT);
                INSERT INTO room_master_table VALUES (42, 'meridian_v3_hash');
                CREATE TABLE assets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, symbol TEXT NOT NULL, quantity REAL NOT NULL);
                INSERT INTO assets (symbol, quantity) VALUES ('AMZN', 20.0), ('BTC', 0.5);
                """.trimIndent()
            )

            // 2. Run exact plaintext -> encrypted migration SQL from SqlCipherMigrator
            runSqlCipher(
                plainDb,
                """
                PRAGMA wal_checkpoint(TRUNCATE);
                PRAGMA journal_mode=DELETE;
                ${SqlCipherMigrator.buildAttachEncryptedSql(encTmp.absolutePath, passphrase)};
                ${SqlCipherMigrator.EXPORT_ENCRYPTED_SQL};
                ${SqlCipherMigrator.DETACH_ENCRYPTED_SQL};
                """.trimIndent()
            )
            assertTrue("Encrypted temp file must exist and be non-empty", encTmp.exists() && encTmp.length() > 0L)

            // 3. Verify encrypted DB rejects plaintext reads (no key)
            val unkeyedExit = ProcessBuilder("sqlcipher", encTmp.absolutePath, "SELECT count(*) FROM assets;")
                .redirectErrorStream(true)
                .start()
                .waitFor()
            assertNotEquals("Encrypted DB must reject unkeyed reads", 0, unkeyedExit)

            // 4. Verify encrypted DB opens with exact passphrase, stamps user_version=3, and contains all rows
            val verifyOut = runSqlCipher(
                encTmp,
                """
                PRAGMA key = '$passphrase';
                PRAGMA user_version = 3;
                SELECT count(*) FROM sqlite_master WHERE type='table';
                SELECT symbol, quantity FROM assets ORDER BY id;
                PRAGMA user_version;
                """.trimIndent()
            )
            assertTrue(verifyOut.contains("AMZN|20.0"))
            assertTrue(verifyOut.contains("BTC|0.5"))
            assertTrue(verifyOut.lines().last().trim() == "3")

            // 5. Run exact encrypted -> plaintext migration SQL from SqlCipherMigrator
            runSqlCipher(
                encTmp,
                """
                PRAGMA key = '$passphrase';
                PRAGMA wal_checkpoint(TRUNCATE);
                PRAGMA journal_mode=DELETE;
                ${SqlCipherMigrator.buildAttachPlaintextSql(plainTmp.absolutePath)};
                ${SqlCipherMigrator.EXPORT_PLAINTEXT_SQL};
                ${SqlCipherMigrator.DETACH_PLAINTEXT_SQL};
                """.trimIndent()
            )
            assertTrue("Plaintext temp file must exist and be non-empty", plainTmp.exists() && plainTmp.length() > 0L)

            // 6. Verify decrypted DB opens without a key and preserves all rows
            val decryptedOut = runSqlCipher(
                plainTmp,
                """
                PRAGMA user_version = 3;
                SELECT symbol, quantity FROM assets ORDER BY id;
                SELECT identity_hash FROM room_master_table;
                """.trimIndent()
            )
            assertTrue(decryptedOut.contains("AMZN|20.0"))
            assertTrue(decryptedOut.contains("BTC|0.5"))
            assertTrue(decryptedOut.contains("meridian_v3_hash"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun runSqlCipher(dbFile: File, sql: String): String {
        val process = ProcessBuilder("sqlcipher", dbFile.absolutePath)
            .redirectErrorStream(true)
            .start()
        process.outputStream.bufferedWriter().use { writer ->
            writer.write(sql)
            writer.newLine()
        }
        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()
        assertEquals("sqlcipher exited with $exitCode: $output", 0, exitCode)
        return output.trim()
    }
}
