package com.meridian.finance.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MeridianDao {

    @Query("SELECT * FROM assets ORDER BY createdAtEpochMs ASC")
    fun observeAssets(): Flow<List<AssetEntity>>

    @Query("SELECT * FROM assets ORDER BY createdAtEpochMs ASC")
    suspend fun getAssetsOnce(): List<AssetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAsset(asset: AssetEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAssets(assets: List<AssetEntity>)

    @Update
    suspend fun updateAsset(asset: AssetEntity)

    @Query("UPDATE assets SET lastClosePriceUsd = :closePriceUsd, lastCloseEpochDay = :epochDay WHERE symbol = :symbol")
    suspend fun updateLastClosePrice(symbol: String, closePriceUsd: Double, epochDay: Long)

    @Query("DELETE FROM assets WHERE id = :id")
    suspend fun deleteAssetById(id: Long)

    @Query("DELETE FROM assets")
    suspend fun deleteAllAssets()

    @Query("SELECT * FROM daily_market_snapshots ORDER BY epochDay ASC")
    fun observeAllSnapshots(): Flow<List<DailyMarketSnapshotEntity>>

    @Query("SELECT * FROM daily_market_snapshots WHERE symbol = :symbol ORDER BY epochDay ASC")
    suspend fun getSnapshotsForSymbol(symbol: String): List<DailyMarketSnapshotEntity>

    @Query("SELECT MAX(epochDay) FROM daily_market_snapshots WHERE symbol = :symbol")
    suspend fun getLatestEpochDayForSymbol(symbol: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSnapshots(snapshots: List<DailyMarketSnapshotEntity>)

    @Query("DELETE FROM daily_market_snapshots WHERE symbol = :symbol")
    suspend fun deleteSnapshotsForSymbol(symbol: String)

    @Query("DELETE FROM daily_market_snapshots")
    suspend fun clearAllSnapshots()

    @Query("SELECT * FROM daily_fx_snapshots ORDER BY epochDay ASC")
    fun observeAllFxSnapshots(): Flow<List<DailyFxSnapshotEntity>>

    @Query("SELECT MAX(epochDay) FROM daily_fx_snapshots WHERE currencyCode = :currencyCode")
    suspend fun getLatestFxEpochDay(currencyCode: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFxSnapshots(snapshots: List<DailyFxSnapshotEntity>)

    @Query("DELETE FROM daily_fx_snapshots")
    suspend fun clearAllFxSnapshots()
}
