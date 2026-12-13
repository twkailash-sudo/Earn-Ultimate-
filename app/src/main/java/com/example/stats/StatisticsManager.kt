package com.example.stats

import android.util.Log
import com.example.data.local.AdRequestEntity
import com.example.data.local.StatsDao
import com.example.data.local.UserStatsEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class UserStatistics(
    val adsToday: Int = 0,
    val rewards: Int = 0,
    val totalAds: Int = 0,
    val totalAdRequests: Int = 0,
    val dayStreak: Int = 1,
    val lastActiveDate: String = ""
)

class StatisticsManager(
    private val statsDao: StatsDao,
    private val dateProvider: () -> String = { currentLocalDateKey() },
    private val timeMillisProvider: () -> Long = { System.currentTimeMillis() }
) {

    val statisticsFlow: Flow<UserStatistics> = statsDao.observeStats().map { entity ->
        if (entity == null) {
            UserStatistics(dayStreak = 1, lastActiveDate = dateProvider())
        } else {
            val today = dateProvider()
            val effectiveAdsToday = if (entity.lastActiveDate == today) entity.adsToday else 0
            UserStatistics(
                adsToday = effectiveAdsToday,
                rewards = entity.rewards,
                totalAds = entity.totalAds,
                totalAdRequests = entity.totalAdRequests,
                dayStreak = maxOf(1, entity.dayStreak),
                lastActiveDate = entity.lastActiveDate
            )
        }
    }

    suspend fun syncCalendarDate(): UserStatistics {
        return try {
            val today = dateProvider()
            val entity = statsDao.ensureDateSynced(today, ::daysBetween)
            entity.toDomain()
        } catch (t: Throwable) {
            safeLogError("Failed to sync calendar date in Room database", t)
            UserStatistics(dayStreak = 1, lastActiveDate = dateProvider())
        }
    }

    /**
     * Atomically verifies requestId has not already been recorded and persists it in Room.
     * Returns true ONLY if the new request was safely stored; returns false on duplicate or DB failure
     * so callers can abort UnityAds.load() and never silently lose tracking.
     */
    suspend fun recordAdRequest(
        requestId: String,
        placementId: String,
        adFormat: String
    ): Boolean {
        return try {
            val existing = statsDao.getAdRequest(requestId)
            if (existing != null) {
                safeLogWarn("Duplicate ad request rejected before load: requestId=$requestId")
                return false
            }
            statsDao.recordAdRequestTx(
                requestId = requestId,
                placementId = placementId,
                adFormat = adFormat,
                todayKey = dateProvider(),
                nowMillis = timeMillisProvider(),
                dayDiffCalculator = ::daysBetween
            )
        } catch (t: Throwable) {
            safeLogError("Database error recording ad request (requestId=$requestId)", t)
            false
        }
    }

    suspend fun markAdLoaded(requestId: String) {
        try {
            statsDao.updateAdRequestStatus(requestId, AdRequestEntity.STATUS_LOADED)
        } catch (t: Throwable) {
            safeLogError("Database error marking ad loaded (requestId=$requestId)", t)
        }
    }

    suspend fun markAdFailed(requestId: String) {
        try {
            statsDao.updateAdRequestStatus(requestId, AdRequestEntity.STATUS_FAILED)
        } catch (t: Throwable) {
            safeLogError("Database error marking ad failed (requestId=$requestId)", t)
        }
    }

    suspend fun markAdSkipped(requestId: String) {
        try {
            statsDao.updateAdRequestStatus(requestId, AdRequestEntity.STATUS_SKIPPED)
        } catch (t: Throwable) {
            safeLogError("Database error marking ad skipped (requestId=$requestId)", t)
        }
    }

    suspend fun markAdCompletedWithoutReward(requestId: String) {
        try {
            statsDao.updateAdRequestStatus(requestId, AdRequestEntity.STATUS_COMPLETED)
        } catch (t: Throwable) {
            safeLogError("Database error marking ad completed (requestId=$requestId)", t)
        }
    }

    /**
     * Counts an impression ONLY after the actual Unity Ads onUnityAdsShowStart callback.
     * Enforces maximum 1 impression per unique requestId inside an atomic Room transaction.
     */
    suspend fun recordAdImpression(requestId: String): Boolean {
        return try {
            statsDao.recordImpressionOnceTx(
                requestId = requestId,
                todayKey = dateProvider(),
                dayDiffCalculator = ::daysBetween
            )
        } catch (t: Throwable) {
            safeLogError("Database error recording impression (requestId=$requestId)", t)
            false
        }
    }

    /**
     * Grants a reward ONLY after official Unity Ads rewarded completion callback confirms COMPLETED.
     * Enforces deduplication via unique transactionId and unique requestId in Room.
     */
    suspend fun grantRewardOnce(
        transactionId: String,
        requestId: String,
        placementId: String
    ): Boolean {
        return try {
            statsDao.grantRewardOnceTx(
                transactionId = transactionId,
                requestId = requestId,
                placementId = placementId,
                todayKey = dateProvider(),
                nowMillis = timeMillisProvider(),
                dayDiffCalculator = ::daysBetween
            )
        } catch (t: Throwable) {
            safeLogError(
                "Database error granting reward (transactionId=$transactionId, requestId=$requestId)",
                t
            )
            false
        }
    }

    private fun UserStatsEntity.toDomain(): UserStatistics = UserStatistics(
        adsToday = adsToday,
        rewards = rewards,
        totalAds = totalAds,
        totalAdRequests = totalAdRequests,
        dayStreak = maxOf(1, dayStreak),
        lastActiveDate = lastActiveDate
    )

    private fun safeLogWarn(message: String) {
        try {
            Log.w(TAG, message)
        } catch (_: Throwable) {
            // Safe fallback in pure JVM unit tests where android.util.Log is stubbed
        }
    }

    private fun safeLogError(message: String, throwable: Throwable) {
        try {
            Log.e(TAG, message, throwable)
        } catch (_: Throwable) {
            // Safe fallback in pure JVM unit tests where android.util.Log is stubbed
        }
    }

    companion object {
        private const val TAG = "StatisticsManager"
        private const val DATE_PATTERN = "yyyy-MM-dd"

        fun currentLocalDateKey(nowMillis: Long = System.currentTimeMillis()): String {
            val formatter = SimpleDateFormat(DATE_PATTERN, Locale.US)
            return formatter.format(Date(nowMillis))
        }

        fun daysBetween(startDateKey: String, endDateKey: String): Long {
            return try {
                val formatter = SimpleDateFormat(DATE_PATTERN, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                    isLenient = false
                }
                val start = formatter.parse(startDateKey) ?: return 0L
                val end = formatter.parse(endDateKey) ?: return 0L
                val startCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                    time = start
                }
                val endCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                    time = end
                }
                val diffMillis = endCal.timeInMillis - startCal.timeInMillis
                TimeUnit.MILLISECONDS.toDays(diffMillis)
            } catch (_: Exception) {
                0L
            }
        }
    }
}
