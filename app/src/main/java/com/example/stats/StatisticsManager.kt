package com.example.stats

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
        val today = dateProvider()
        val entity = statsDao.ensureDateSynced(today, ::daysBetween)
        return entity.toDomain()
    }

    /**
     * Records a single actual Unity Ads load request. Never increments impressions or rewards.
     */
    suspend fun recordAdRequest(
        requestId: String,
        placementId: String,
        adFormat: String
    ): Boolean {
        return statsDao.recordAdRequestTx(
            requestId = requestId,
            placementId = placementId,
            adFormat = adFormat,
            todayKey = dateProvider(),
            nowMillis = timeMillisProvider(),
            dayDiffCalculator = ::daysBetween
        )
    }

    suspend fun markAdLoaded(requestId: String) {
        statsDao.updateAdRequestStatus(requestId, AdRequestEntity.STATUS_LOADED)
    }

    suspend fun markAdFailed(requestId: String) {
        statsDao.updateAdRequestStatus(requestId, AdRequestEntity.STATUS_FAILED)
    }

    suspend fun markAdSkipped(requestId: String) {
        statsDao.updateAdRequestStatus(requestId, AdRequestEntity.STATUS_SKIPPED)
    }

    suspend fun markAdCompletedWithoutReward(requestId: String) {
        statsDao.updateAdRequestStatus(requestId, AdRequestEntity.STATUS_COMPLETED)
    }

    /**
     * Counts an impression ONLY after the actual Unity Ads onUnityAdsShowStart callback.
     * Enforces maximum 1 impression per unique requestId at the SQLite layer.
     */
    suspend fun recordAdImpression(requestId: String): Boolean {
        return statsDao.recordImpressionOnceTx(
            requestId = requestId,
            todayKey = dateProvider(),
            dayDiffCalculator = ::daysBetween
        )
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
        return statsDao.grantRewardOnceTx(
            transactionId = transactionId,
            requestId = requestId,
            placementId = placementId,
            todayKey = dateProvider(),
            nowMillis = timeMillisProvider(),
            dayDiffCalculator = ::daysBetween
        )
    }

    private fun UserStatsEntity.toDomain(): UserStatistics = UserStatistics(
        adsToday = adsToday,
        rewards = rewards,
        totalAds = totalAds,
        totalAdRequests = totalAdRequests,
        dayStreak = maxOf(1, dayStreak),
        lastActiveDate = lastActiveDate
    )

    companion object {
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
