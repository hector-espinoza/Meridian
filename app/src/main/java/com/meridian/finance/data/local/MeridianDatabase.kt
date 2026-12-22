package com.meridian.finance.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        AssetEntity::class,
        DailyMarketSnapshotEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class MeridianDatabase : RoomDatabase() {
    abstract fun meridianDao(): MeridianDao

    companion object {
        const val DB_NAME = "meridian_local_eod.db"

        /**
         * Lossless schema upgrade from v1 -> v2 adding equity vesting and tax-withholding columns.
         * Preserves existing assets in both plaintext and SQLCipher-encrypted databases.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE assets ADD COLUMN isVesting INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE assets ADD COLUMN vestingEpochDay INTEGER")
                db.execSQL("ALTER TABLE assets ADD COLUMN taxWithholdingPercent REAL NOT NULL DEFAULT 0.35")
            }
        }

        @Volatile
        private var sqlCipherLoaded = false

        fun ensureSqlCipherLoaded() {
            if (!sqlCipherLoaded) {
                synchronized(this) {
                    if (!sqlCipherLoaded) {
                        System.loadLibrary("sqlcipher")
                        sqlCipherLoaded = true
                    }
                }
            }
        }

        /**
         * Opens either a standard plaintext Room DB (when [passphrase] is null)
         * or a SQLCipher AES-256 encrypted Room DB (when [passphrase] is non-null).
         */
        fun open(context: Context, passphrase: ByteArray?): MeridianDatabase {
            val builder = Room.databaseBuilder(
                context.applicationContext,
                MeridianDatabase::class.java,
                DB_NAME
            )
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration(dropAllTables = true)

            if (passphrase != null) {
                ensureSqlCipherLoaded()
                // SupportOpenHelperFactory clears the byte array it receives, so pass a dedicated copy
                builder.openHelperFactory(SupportOpenHelperFactory(passphrase.copyOf()))
            }
            return builder.build()
        }
    }
}
