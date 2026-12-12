package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface StatsDao {

    @Query("SELECT * FROM user_stats WHERE id = :id LIMIT 1")
    fun observeStats(id: Int = UserStatsEntity.SINGLETON_ID): Flow<UserStatsEntity?>

    @Query("SELECT * FROM user_stats WHERE id = :id LIMIT 1")
    suspend fun getStatsOnce(id: Int = UserStatsEntity.SINGLETON_ID): UserStatsEntity?

    @Upsert
    suspend fun upsertStats(stats: UserStatsEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAdRequest(request: AdRequestEntity): Long

    @Query("SELECT * FROM ad_requests WHERE requestId = :requestId LIMIT 1")
    suspend fun getAdRequest(requestId: String): AdRequestEntity?

    @Query("UPDATE ad_requests SET status = :status WHERE requestId = :requestId")
    suspend fun updateAdRequestStatus(requestId: String, status: String)

    @Query(
        "UPDATE ad_requests SET status = :status, impressionRecorded = 1 " +
            "WHERE requestId = :requestId AND impressionRecorded = 0"
    )
    suspend fun markImpressionIfNotRecorded(
        requestId: String,
        status: String = AdRequestEntity.STATUS_IMPRESSION_STARTED
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRewardTransaction(transaction: RewardTransactionEntity): Long

    @Query("SELECT COUNT(*) FROM ad_requests")
    suspend fun countAdRequests(): Int

    @Query("SELECT COUNT(*) FROM reward_transactions")
    suspend fun countRewardTransactions(): Int

    @Transaction
    suspend fun ensureDateSynced(todayKey: String, dayDiffCalculator: (String, String) -> Long): UserStatsEntity {
        val current = getStatsOnce()
        if (current == null) {
            val initial = UserStatsEntity(
                id = UserStatsEntity.SINGLETON_ID,
                adsToday = 0,
                totalAds = 0,
                rewards = 0,
                totalAdRequests = 0,
                dayStreak = 1,
                lastActiveDate = todayKey
            )
            upsertStats(initial)
            return initial
        }

        if (current.lastActiveDate == todayKey) {
            return current
        }

        val updatedStreak = if (current.lastActiveDate.isBlank()) {
            maxOf(1, current.dayStreak)
        } else {
            val diff = dayDiffCalculator(current.lastActiveDate, todayKey)
            when {
                diff == 1L -> current.dayStreak + 1
                diff > 1L -> 1
                else -> maxOf(1, current.dayStreak)
            }
        }

        // Reset ONLY adsToday when the calendar date changes. Never reset totalAds or rewards.
        val rolled = current.copy(
            adsToday = 0,
            dayStreak = updatedStreak,
            lastActiveDate = todayKey
        )
        upsertStats(rolled)
        return rolled
    }

    @Transaction
    suspend fun recordAdRequestTx(
        requestId: String,
        placementId: String,
        adFormat: String,
        todayKey: String,
        nowMillis: Long,
        dayDiffCalculator: (String, String) -> Long
    ): Boolean {
        val stats = ensureDateSynced(todayKey, dayDiffCalculator)
        val insertedRowId = insertAdRequest(
            AdRequestEntity(
                requestId = requestId,
                placementId = placementId,
                adFormat = adFormat,
                status = AdRequestEntity.STATUS_REQUESTED,
                impressionRecorded = false,
                createdAtMillis = nowMillis,
                dateKey = todayKey
            )
        )
        if (insertedRowId == -1L) {
            return false
        }
        upsertStats(stats.copy(totalAdRequests = stats.totalAdRequests + 1))
        return true
    }

    @Transaction
    suspend fun recordImpressionOnceTx(
        requestId: String,
        todayKey: String,
        dayDiffCalculator: (String, String) -> Long
    ): Boolean {
        val stats = ensureDateSynced(todayKey, dayDiffCalculator)
        val updatedRows = markImpressionIfNotRecorded(requestId)
        if (updatedRows <= 0) {
            return false
        }
        upsertStats(
            stats.copy(
                adsToday = stats.adsToday + 1,
                totalAds = stats.totalAds + 1
            )
        )
        return true
    }

    @Transaction
    suspend fun grantRewardOnceTx(
        transactionId: String,
        requestId: String,
        placementId: String,
        todayKey: String,
        nowMillis: Long,
        dayDiffCalculator: (String, String) -> Long
    ): Boolean {
        val stats = ensureDateSynced(todayKey, dayDiffCalculator)
        val request = getAdRequest(requestId) ?: return false
        if (request.adFormat != "REWARDED") {
            return false
        }
        val insertedRowId = insertRewardTransaction(
            RewardTransactionEntity(
                transactionId = transactionId,
                requestId = requestId,
                placementId = placementId,
                grantedAtMillis = nowMillis,
                dateKey = todayKey
            )
        )
        if (insertedRowId == -1L) {
            return false
        }
        updateAdRequestStatus(requestId, AdRequestEntity.STATUS_COMPLETED)
        upsertStats(stats.copy(rewards = stats.rewards + 1))
        return true
    }
}
