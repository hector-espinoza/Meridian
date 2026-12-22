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
        val plainDb = SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            ByteArray(0),
            null,
            SQLiteDatabase.OPEN_READWRITE,
            null
        )
        try {
            val userVersion = plainDb.version
            plainDb.rawExecSQL("ATTACH DATABASE '${tempEncrypted.absolutePath}' AS encrypted KEY \"$hexKey\"")
            plainDb.rawExecSQL("SELECT sqlcipher_export('encrypted')")
            plainDb.rawExecSQL("PRAGMA encrypted.user_version = $userVersion")
            plainDb.rawExecSQL("DETACH DATABASE encrypted")
        } finally {
            plainDb.close()
        }

        swapDatabaseFile(dbFile, tempEncrypted)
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

        val encryptedDb = SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            dek.copyOf(),
            null,
            SQLiteDatabase.OPEN_READWRITE,
            null
        )
        try {
            val userVersion = encryptedDb.version
            encryptedDb.rawExecSQL("ATTACH DATABASE '${tempPlain.absolutePath}' AS plaintext KEY ''")
            encryptedDb.rawExecSQL("SELECT sqlcipher_export('plaintext')")
            encryptedDb.rawExecSQL("PRAGMA plaintext.user_version = $userVersion")
            encryptedDb.rawExecSQL("DETACH DATABASE plaintext")
        } finally {
            encryptedDb.close()
        }

        swapDatabaseFile(dbFile, tempPlain)
    }

    private fun swapDatabaseFile(original: File, replacement: File) {
        // Remove WAL / SHM / journal files before replacing the primary SQLite file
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
            // Rollback safely if rename fails
            backup.renameTo(original)
            error("Failed to swap migrated database into place")
        }
    }
}
