package com.meridian.finance.security

import android.content.Context
import com.meridian.finance.data.local.MeridianDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/**
 * Performs lossless, atomic opt-in and opt-out Room SQLite migrations between plaintext
 * and SQLCipher AES-256 encrypted storage using SQLCipher's native `sqlcipher_export`.
 *
 * Reliability & security hardening:
 * - Disables WAL on the migration connection and checkpoints `-wal` (`PRAGMA wal_checkpoint(TRUNCATE)`)
 *   so `ATTACH`, `sqlcipher_export`, and `DETACH` all execute on a single primary connection
 *   (preventing `unknown database encrypted` connection-pool errors on Android).
 * - Uses `EnvelopeCryptoEngine.toSqlCipherPassphrase(dek)` identically in `ATTACH ... KEY '...'`
 *   and `SupportOpenHelperFactory` so keys always match 100%.
 * - Sets `user_version` and verifies the migrated temp database opens cleanly with the target key
 *   BEFORE swapping over the live database file.
 * - Cleans up temporary migration files on any failure so unencrypted temp artifacts never persist.
 */
object SqlCipherMigrator {

    /**
     * Critical for SQLCipher `ATTACH DATABASE`: SQLite propagates the primary connection's open
     * flags to attached databases. Opening with `OPEN_READWRITE` alone (without
     * `CREATE_IF_NECESSARY`) causes `ATTACH DATABASE '<new_tmp_file>'` to fail with
     * `SQLITE_CANTOPEN (code 14)` because the destination temp file does not exist yet.
     */
    internal const val MIGRATION_OPEN_FLAGS: Int =
        SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY

    internal const val EXPORT_ENCRYPTED_SQL: String = "SELECT sqlcipher_export('encrypted')"
    internal const val DETACH_ENCRYPTED_SQL: String = "DETACH DATABASE encrypted"
    internal const val EXPORT_PLAINTEXT_SQL: String = "SELECT sqlcipher_export('plaintext')"
    internal const val DETACH_PLAINTEXT_SQL: String = "DETACH DATABASE plaintext"

    internal fun buildAttachEncryptedSql(targetPath: String, passphrase: String): String =
        "ATTACH DATABASE '${escapeSqlString(targetPath)}' AS encrypted KEY '${escapeSqlString(passphrase)}'"

    internal fun buildAttachPlaintextSql(targetPath: String): String =
        "ATTACH DATABASE '${escapeSqlString(targetPath)}' AS plaintext KEY ''"

    suspend fun migratePlaintextToEncrypted(
        context: Context,
        dek: ByteArray,
        dbName: String = MeridianDatabase.DB_NAME
    ) = withContext(Dispatchers.IO) {
        MeridianDatabase.ensureSqlCipherLoaded()
        val dbFile = context.getDatabasePath(dbName)
        if (!dbFile.exists()) return@withContext

        dbFile.parentFile?.mkdirs()
        val tempEncrypted = File(dbFile.parentFile, "$dbName.enc.tmp")
        deleteDbAndSidecars(tempEncrypted)

        val passphrase = EnvelopeCryptoEngine.toSqlCipherPassphrase(dek)
        val keyBytes = EnvelopeCryptoEngine.toSqlCipherKeyBytes(dek)

        val userVersion: Int
        val plainDb = SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            ByteArray(0),
            null,
            MIGRATION_OPEN_FLAGS,
            null
        )
        try {
            checkpointWal(plainDb)
            plainDb.disableWriteAheadLogging()
            setJournalModeDelete(plainDb)
            userVersion = plainDb.version
            plainDb.execSQL(buildAttachEncryptedSql(tempEncrypted.absolutePath, passphrase))
            try {
                plainDb.rawQuery(EXPORT_ENCRYPTED_SQL, null).use { cursor ->
                    while (cursor.moveToNext()) {
                        // Step export statement to completion
                    }
                }
            } finally {
                runCatching { plainDb.execSQL(DETACH_ENCRYPTED_SQL) }
            }
        } catch (t: Throwable) {
            deleteDbAndSidecars(tempEncrypted)
            EnvelopeCryptoEngine.zeroize(keyBytes)
            throw t
        } finally {
            plainDb.close()
        }

        // Verify the newly encrypted temp DB opens cleanly with the exact same key bytes
        // and stamp Room's user_version before swapping over the live file.
        val verifyKey = keyBytes.copyOf()
        try {
            check(tempEncrypted.exists() && tempEncrypted.length() > 0L) {
                "Encrypted database export produced an empty file"
            }
            val verifyDb = SQLiteDatabase.openDatabase(
                tempEncrypted.absolutePath,
                verifyKey,
                null,
                MIGRATION_OPEN_FLAGS,
                null
            )
            try {
                verifyDb.version = userVersion
                check(verifyDb.version == userVersion) {
                    "Encrypted database version mismatch after migration"
                }
                verifyDb.rawQuery(
                    "SELECT count(*) FROM sqlite_master WHERE type='table'",
                    null
                ).use { cursor ->
                    check(cursor.moveToFirst() && cursor.getInt(0) > 0) {
                        "Encrypted database verification failed: no tables exported"
                    }
                }
                checkpointWal(verifyDb)
            } finally {
                verifyDb.close()
            }
            swapDatabaseFile(dbFile, tempEncrypted)
        } catch (t: Throwable) {
            deleteDbAndSidecars(tempEncrypted)
            throw t
        } finally {
            EnvelopeCryptoEngine.zeroize(keyBytes)
            EnvelopeCryptoEngine.zeroize(verifyKey)
        }
    }

    suspend fun migrateEncryptedToPlaintext(
        context: Context,
        dek: ByteArray,
        dbName: String = MeridianDatabase.DB_NAME
    ) = withContext(Dispatchers.IO) {
        MeridianDatabase.ensureSqlCipherLoaded()
        val dbFile = context.getDatabasePath(dbName)
        if (!dbFile.exists()) return@withContext

        dbFile.parentFile?.mkdirs()
        val tempPlain = File(dbFile.parentFile, "$dbName.plain.tmp")
        deleteDbAndSidecars(tempPlain)

        val keyBytes = EnvelopeCryptoEngine.toSqlCipherKeyBytes(dek)
        val openKeyCopy = keyBytes.copyOf()
        val userVersion: Int

        val encryptedDb = try {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                openKeyCopy,
                null,
                MIGRATION_OPEN_FLAGS,
                null
            )
        } catch (t: Throwable) {
            EnvelopeCryptoEngine.zeroize(keyBytes)
            EnvelopeCryptoEngine.zeroize(openKeyCopy)
            throw t
        }
        try {
            checkpointWal(encryptedDb)
            encryptedDb.disableWriteAheadLogging()
            setJournalModeDelete(encryptedDb)
            userVersion = encryptedDb.version
            encryptedDb.execSQL(buildAttachPlaintextSql(tempPlain.absolutePath))
            try {
                encryptedDb.rawQuery(EXPORT_PLAINTEXT_SQL, null).use { cursor ->
                    while (cursor.moveToNext()) {
                        // Step export statement to completion
                    }
                }
            } finally {
                runCatching { encryptedDb.execSQL(DETACH_PLAINTEXT_SQL) }
            }
        } catch (t: Throwable) {
            deleteDbAndSidecars(tempPlain)
            throw t
        } finally {
            encryptedDb.close()
            EnvelopeCryptoEngine.zeroize(keyBytes)
            EnvelopeCryptoEngine.zeroize(openKeyCopy)
        }

        try {
            check(tempPlain.exists() && tempPlain.length() > 0L) {
                "Plaintext database export produced an empty file"
            }
            val verifyPlain = SQLiteDatabase.openDatabase(
                tempPlain.absolutePath,
                ByteArray(0),
                null,
                MIGRATION_OPEN_FLAGS,
                null
            )
            try {
                verifyPlain.version = userVersion
                check(verifyPlain.version == userVersion) {
                    "Plaintext database version mismatch after migration"
                }
                verifyPlain.rawQuery(
                    "SELECT count(*) FROM sqlite_master WHERE type='table'",
                    null
                ).use { cursor ->
                    check(cursor.moveToFirst() && cursor.getInt(0) > 0) {
                        "Plaintext database verification failed: no tables exported"
                    }
                }
                checkpointWal(verifyPlain)
            } finally {
                verifyPlain.close()
            }
            swapDatabaseFile(dbFile, tempPlain)
        } catch (t: Throwable) {
            deleteDbAndSidecars(tempPlain)
            throw t
        }
    }

    internal fun escapeSqlString(value: String): String = value.replace("'", "''")

    private fun checkpointWal(db: SQLiteDatabase) {
        runCatching {
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getInt(0)
                }
            }
        }
    }

    private fun setJournalModeDelete(db: SQLiteDatabase) {
        runCatching {
            db.rawQuery("PRAGMA journal_mode=DELETE", null).use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)
                }
            }
        }
    }

    private fun deleteDbAndSidecars(file: File) {
        if (file.exists()) file.delete()
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            val sidecar = File(file.path + suffix)
            if (sidecar.exists()) sidecar.delete()
        }
    }

    private fun swapDatabaseFile(original: File, replacement: File) {
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            val sidecar = File(original.path + suffix)
            if (sidecar.exists()) sidecar.delete()
        }
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            val sidecar = File(replacement.path + suffix)
            if (sidecar.exists()) sidecar.delete()
        }
        val backup = File(original.path + ".bak")
        if (backup.exists()) backup.delete()

        check(original.renameTo(backup)) { "Failed to stage original database backup" }
        if (replacement.renameTo(original)) {
            backup.delete()
        } else {
            backup.renameTo(original)
            error("Failed to swap migrated database into place")
        }
    }
}
