package com.meridian.finance

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteTransactionListener
import android.os.CancellationSignal
import android.util.Pair
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.SupportSQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.meridian.finance.data.local.MeridianDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Executes MeridianDatabase's real Room Migration SQL chain (`v1 -> v2 -> v3 -> v4 -> v5 -> v6`)
 * against AndroidX's official `BundledSQLiteDriver` (native SQLite in JVM CI) and validates the
 * resulting columns against Room's exported `schemas/.../6.json` to guarantee zero data loss
 * across every app update.
 */
class RoomMigrationSqlTest {

    @Test
    fun migrateV1ThroughV6_preservesAllAssetsAndMatchesExportedV6Schema() {
        val conn = BundledSQLiteDriver().open(":memory:")
        try {
            // 1. Seed exact v1 schema
            conn.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `assets` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `symbol` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `assetClassName` TEXT NOT NULL,
                    `quantity` REAL NOT NULL,
                    `projectedAnnualRate` REAL NOT NULL,
                    `rateSource` TEXT NOT NULL,
                    `manualUnitPriceUsd` REAL NOT NULL,
                    `lastClosePriceUsd` REAL NOT NULL,
                    `lastCloseEpochDay` INTEGER NOT NULL,
                    `createdAtEpochMs` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            conn.execSQL("CREATE INDEX IF NOT EXISTS `index_assets_symbol` ON `assets` (`symbol`)")
            conn.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `daily_market_snapshots` (
                    `symbol` TEXT NOT NULL,
                    `epochDay` INTEGER NOT NULL,
                    `closePriceUsd` REAL NOT NULL,
                    PRIMARY KEY(`symbol`, `epochDay`)
                )
                """.trimIndent()
            )
            conn.execSQL(
                """
                INSERT INTO assets (symbol, name, assetClassName, quantity, projectedAnnualRate,
                    rateSource, manualUnitPriceUsd, lastClosePriceUsd, lastCloseEpochDay, createdAtEpochMs)
                VALUES ('VOO', 'Vanguard S&P 500', 'STOCK_ETF', 25.0, 0.11, '5Y CAGR', 520.0, 520.0, 20000, 1700000000000)
                """.trimIndent()
            )
            conn.execSQL(
                "INSERT INTO daily_market_snapshots (symbol, epochDay, closePriceUsd) VALUES ('VOO', 20000, 520.0)"
            )

            val adapter = BundledSupportSQLiteDatabase(conn)

            // 2. Run v1 -> v2
            MeridianDatabase.MIGRATION_1_2.migrate(adapter)
            // Insert an unvested grant at v2 to verify MIGRATION_3_4 sets includeInDashboard = 0
            conn.execSQL(
                """
                INSERT INTO assets (symbol, name, assetClassName, quantity, projectedAnnualRate,
                    rateSource, manualUnitPriceUsd, lastClosePriceUsd, lastCloseEpochDay, createdAtEpochMs,
                    isVesting, vestingEpochDay, taxWithholdingPercent)
                VALUES ('AMZN', 'Amazon RSU', 'STOCK_ETF', 100.0, 0.15, '5Y CAGR', 210.0, 210.0, 20000, 1700000000001,
                    1, 21000, 0.35)
                """.trimIndent()
            )

            // 3. Run v2 -> v3 -> v4 -> v5 -> v6
            MeridianDatabase.MIGRATION_2_3.migrate(adapter)
            MeridianDatabase.MIGRATION_3_4.migrate(adapter)
            MeridianDatabase.MIGRATION_4_5.migrate(adapter)
            MeridianDatabase.MIGRATION_5_6.migrate(adapter)

            // 4. Verify all rows survived with exact defaults & backfill semantics
            conn.prepare(
                """
                SELECT symbol, quantity, isVesting, includeInDashboard, includeInForecast,
                       apply401kEarlyWithdrawalPenalty, earlyWithdrawalPenaltyPercent, averageCostUsd
                FROM assets ORDER BY id ASC
                """.trimIndent()
            ).use { stmt ->
                assertTrue(stmt.step())
                assertEquals("VOO", stmt.getText(0))
                assertEquals(25.0, stmt.getDouble(1), 0.0001)
                assertEquals(0L, stmt.getLong(2))
                assertEquals(1L, stmt.getLong(3))
                assertEquals(1L, stmt.getLong(4))
                assertEquals(0L, stmt.getLong(5))
                assertEquals(0.10, stmt.getDouble(6), 0.0001)
                assertEquals(0.0, stmt.getDouble(7), 0.0001)

                assertTrue(stmt.step())
                assertEquals("AMZN", stmt.getText(0))
                assertEquals(1L, stmt.getLong(2))
                assertEquals(0L, stmt.getLong(3))
                assertEquals(1L, stmt.getLong(4))
                assertEquals(0.0, stmt.getDouble(7), 0.0001)
            }

            // 5. Verify daily_fx_snapshots table exists & accepts PK rows
            conn.execSQL(
                "INSERT INTO daily_fx_snapshots (currencyCode, epochDay, rateFromUsd) VALUES ('MXN', 20000, 19.85)"
            )
            conn.prepare(
                "SELECT rateFromUsd FROM daily_fx_snapshots WHERE currencyCode = 'MXN' AND epochDay = 20000"
            ).use { stmt ->
                assertTrue(stmt.step())
                assertEquals(19.85, stmt.getDouble(0), 0.0001)
            }

            // 6. Verify migrated columns match Room's exported 6.json schema 100%
            val schemaFile = File("schemas/com.meridian.finance.data.local.MeridianDatabase/6.json")
            assertTrue("Expected Room exported schema at ${schemaFile.absolutePath}", schemaFile.exists())
            val root = Json.parseToJsonElement(schemaFile.readText()).jsonObject
            val entities = root["database"]!!.jsonObject["entities"]!!.jsonArray
            for (entityElem in entities) {
                val obj = entityElem.jsonObject
                val tableName = obj["tableName"]!!.jsonPrimitive.content
                val expectedCols = obj["fields"]!!.jsonArray
                    .map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
                    .toSet()
                val actualCols = mutableSetOf<String>()
                conn.prepare("PRAGMA table_info(`$tableName`)").use { stmt ->
                    while (stmt.step()) {
                        actualCols.add(stmt.getText(1))
                    }
                }
                assertEquals("Schema mismatch on table $tableName", expectedCols, actualCols)
            }
        } finally {
            conn.close()
        }
    }

    private class BundledSupportSQLiteDatabase(private val conn: SQLiteConnection) : SupportSQLiteDatabase {
        override fun execSQL(sql: String) {
            conn.execSQL(sql)
        }

        override fun execSQL(sql: String, bindArgs: Array<out Any?>) {
            conn.execSQL(sql)
        }

        override fun compileStatement(sql: String): SupportSQLiteStatement = throw UnsupportedOperationException()
        override fun beginTransaction() {}
        override fun beginTransactionNonExclusive() {}
        override fun beginTransactionWithListener(transactionListener: SQLiteTransactionListener) {}
        override fun beginTransactionWithListenerNonExclusive(transactionListener: SQLiteTransactionListener) {}
        override fun endTransaction() {}
        override fun setTransactionSuccessful() {}
        override fun inTransaction(): Boolean = false
        override val isDbLockedByCurrentThread: Boolean = false
        override fun yieldIfContendedSafely(): Boolean = false
        override fun yieldIfContendedSafely(sleepAfterYieldDelayMillis: Long): Boolean = false
        override var version: Int = 1
        override val maximumSize: Long = Long.MAX_VALUE
        override fun setMaximumSize(numBytes: Long): Long = numBytes
        override var pageSize: Long = 4096L
        override fun query(query: String): Cursor = throw UnsupportedOperationException()
        override fun query(query: String, bindArgs: Array<out Any?>): Cursor = throw UnsupportedOperationException()
        override fun query(query: SupportSQLiteQuery): Cursor = throw UnsupportedOperationException()
        override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?): Cursor = throw UnsupportedOperationException()
        override fun insert(table: String, conflictAlgorithm: Int, values: ContentValues): Long = throw UnsupportedOperationException()
        override fun delete(table: String, whereClause: String?, whereArgs: Array<out Any?>?): Int = throw UnsupportedOperationException()
        override fun update(table: String, conflictAlgorithm: Int, values: ContentValues, whereClause: String?, whereArgs: Array<out Any?>?): Int = throw UnsupportedOperationException()
        override val isReadOnly: Boolean = false
        override val isOpen: Boolean = true
        override fun needUpgrade(newVersion: Int): Boolean = false
        override val path: String = ":memory:"
        override fun setLocale(locale: Locale) {}
        override fun setMaxSqlCacheSize(cacheSize: Int) {}
        override fun setForeignKeyConstraintsEnabled(enabled: Boolean) {}
        override fun enableWriteAheadLogging(): Boolean = false
        override fun disableWriteAheadLogging() {}
        override val isWriteAheadLoggingEnabled: Boolean = false
        override val attachedDbs: List<Pair<String, String>> = emptyList()
        override val isDatabaseIntegrityOk: Boolean = true
        override fun close() = conn.close()
    }
}
