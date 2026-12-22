package com.meridian.finance.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.meridian.finance.security.EnvelopeCryptoEngine
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        AssetEntity::class,
        DailyMarketSnapshotEntity::class
    ],
    version = 3,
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

        /**
         * Lossless schema upgrade from v2 -> v3 adding Real Estate country, address,
         * ownership/mortgage balance, monthly payment, and mortgage APR columns.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE assets ADD COLUMN propertyCountry TEXT NOT NULL DEFAULT 'US'")
                db.execSQL("ALTER TABLE assets ADD COLUMN propertyAddress TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE assets ADD COLUMN isMortgaged INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE assets ADD COLUMN mortgageBalanceUsd REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE assets ADD COLUMN mortgageMonthlyPaymentUsd REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE assets ADD COLUMN mortgageAnnualInterestRate REAL NOT NULL DEFAULT 0.065")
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
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3)

            if (passphrase != null) {
                ensureSqlCipherLoaded()
                // Derive exact ASCII hex key bytes matching SqlCipherMigrator's ATTACH KEY '...'.
                // SupportOpenHelperFactory clears the byte array it receives, so pass a fresh copy.
                val keyBytes = EnvelopeCryptoEngine.toSqlCipherKeyBytes(passphrase)
                builder.openHelperFactory(SupportOpenHelperFactory(keyBytes))
            }
            return builder.build()
        }
    }
}
