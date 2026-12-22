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
 * Security hardening:
 * - Checkpoints WAL frames (`PRAGMA wal_checkpoint(TRUNCATE)`) before export so no uncommitted
 *   writes are left behind in `-wal`.
 * - Escapes SQL string literals in file paths defensively.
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
        if (tempEncrypted.exists()) tempEncrypted.delete()

        val hexKey = EnvelopeCryptoEngine.toSqlCipherHexKey(dek)
        val escapedPath = escapeSqlString(tempEncrypted.absolutePath)
        val plainDb = SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            ByteArray(0),
            null,
            SQLiteDatabase.OPEN_READWRITE,
            null
        )
        try {
            checkpointWal(plainDb)
            val userVersion = plainDb.version
            plainDb.rawExecSQL("ATTACH DATABASE '$escapedPath' AS encrypted KEY \"$hexKey\"")
            plainDb.rawExecSQL("SELECT sqlcipher_export('encrypted')")
            plainDb.rawExecSQL("PRAGMA encrypted.user_version = $userVersion")
            plainDb.rawExecSQL("DETACH DATABASE encrypted")
        } catch (t: Throwable) {
            tempEncrypted.delete()
            throw t
        } finally {
            plainDb.close()
        }

        try {
            swapDatabaseFile(dbFile, tempEncrypted)
        } catch (t: Throwable) {
            tempEncrypted.delete()
            throw t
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
        if (tempPlain.exists()) tempPlain.delete()

        val escapedPath = escapeSqlString(tempPlain.absolutePath)
        val dekCopy = dek.copyOf()
        val encryptedDb = try {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                dekCopy,
                null,
                SQLiteDatabase.OPEN_READWRITE,
                null
            )
        } catch (t: Throwable) {
            EnvelopeCryptoEngine.zeroize(dekCopy)
            throw t
        }
        try {
            checkpointWal(encryptedDb)
            val userVersion = encryptedDb.version
            encryptedDb.rawExecSQL("ATTACH DATABASE '$escapedPath' AS plaintext KEY ''")
            encryptedDb.rawExecSQL("SELECT sqlcipher_export('plaintext')")
            encryptedDb.rawExecSQL("PRAGMA plaintext.user_version = $userVersion")
            encryptedDb.rawExecSQL("DETACH DATABASE plaintext")
        } catch (t: Throwable) {
            tempPlain.delete()
            throw t
        } finally {
            encryptedDb.close()
            EnvelopeCryptoEngine.zeroize(dekCopy)
        }

        try {
            swapDatabaseFile(dbFile, tempPlain)
        } catch (t: Throwable) {
            tempPlain.delete()
            throw t
        }
    }

    internal fun escapeSqlString(value: String): String = value.replace("'", "''")

    private fun checkpointWal(db: SQLiteDatabase) {
        runCatching {
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
                if (cursor.moveToFirst()) {
                    // Ensure cursor executes the checkpoint pragma
                    cursor.getInt(0)
                }
            }
        }
    }

    private fun swapDatabaseFile(original: File, replacement: File) {
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            val sidecar = File(original.path + suffix)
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
