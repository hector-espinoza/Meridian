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

    suspend fun migratePlaintextToEncrypted(
        context: Context,
        dek: ByteArray,
        dbName: String = MeridianDatabase.DB_NAME
    ) = withContext(Dispatchers.IO) {
        MeridianDatabase.ensureSqlCipherLoaded()
        val dbFile = context.getDatabasePath(dbName)
        if (!dbFile.exists()) return@withContext

        val tempEncrypted = File(dbFile.parentFile, "$dbName.enc.tmp")
        deleteDbAndSidecars(tempEncrypted)

        val passphrase = EnvelopeCryptoEngine.toSqlCipherPassphrase(dek)
        val keyBytes = EnvelopeCryptoEngine.toSqlCipherKeyBytes(dek)
        val escapedPath = escapeSqlString(tempEncrypted.absolutePath)
        val escapedKey = escapeSqlString(passphrase)

        val userVersion: Int
        val plainDb = SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            ByteArray(0),
            null,
            SQLiteDatabase.OPEN_READWRITE,
            null
        )
        try {
            checkpointWal(plainDb)
            plainDb.disableWriteAheadLogging()
            userVersion = plainDb.version
            plainDb.execSQL("ATTACH DATABASE '$escapedPath' AS encrypted KEY '$escapedKey'")
            try {
                plainDb.rawQuery("SELECT sqlcipher_export('encrypted')", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        // Step export statement to completion
                    }
                }
            } finally {
                runCatching { plainDb.execSQL("DETACH DATABASE encrypted") }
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
            val verifyDb = SQLiteDatabase.openDatabase(
                tempEncrypted.absolutePath,
                verifyKey,
                null,
                SQLiteDatabase.OPEN_READWRITE,
                null
            )
            try {
                verifyDb.version = userVersion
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

        val tempPlain = File(dbFile.parentFile, "$dbName.plain.tmp")
        deleteDbAndSidecars(tempPlain)

        val escapedPath = escapeSqlString(tempPlain.absolutePath)
        val keyBytes = EnvelopeCryptoEngine.toSqlCipherKeyBytes(dek)
        val openKeyCopy = keyBytes.copyOf()
        val userVersion: Int

        val encryptedDb = try {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                openKeyCopy,
                null,
                SQLiteDatabase.OPEN_READWRITE,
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
            userVersion = encryptedDb.version
            encryptedDb.execSQL("ATTACH DATABASE '$escapedPath' AS plaintext KEY ''")
            try {
                encryptedDb.rawQuery("SELECT sqlcipher_export('plaintext')", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        // Step export statement to completion
                    }
                }
            } finally {
                runCatching { encryptedDb.execSQL("DETACH DATABASE plaintext") }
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
            val verifyPlain = SQLiteDatabase.openDatabase(
                tempPlain.absolutePath,
                ByteArray(0),
                null,
                SQLiteDatabase.OPEN_READWRITE,
                null
            )
            try {
                verifyPlain.version = userVersion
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
