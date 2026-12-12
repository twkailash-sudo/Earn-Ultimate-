package com.example

import com.example.ads.UnityAdsConfig
import com.example.data.local.AdRequestEntity
import com.example.data.local.RewardTransactionEntity
import com.example.data.local.StatsDao
import com.example.data.local.UserStatsEntity
import com.example.stats.StatisticsManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EarnUltimateUnitTest {

    @Test
    fun `unity ads configuration values match exact user specification`() {
        assertEquals("800490832", UnityAdsConfig.GAME_ID)
        assertEquals("BP_Rewarded_Android", UnityAdsConfig.REWARDED_AD_UNIT_ID)
        assertEquals("BP_Interstitial_Android", UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID)
        assertEquals("@Selflearning69", UnityAdsConfig.TELEGRAM_HANDLE)
        assertFalse(UnityAdsConfig.TEST_MODE)
    }

    @Test
    fun `one request produces at most one impression and one deduplicated reward`() = runTest {
        val fakeDao = InMemoryStatsDao()
        var today = "2026-12-11"
        val manager = StatisticsManager(
            statsDao = fakeDao,
            dateProvider = { today },
            timeMillisProvider = { 1_700_000_000_000L }
        )

        manager.syncCalendarDate()
        assertTrue(manager.recordAdRequest("req-1", UnityAdsConfig.REWARDED_AD_UNIT_ID, "REWARDED"))
        // Duplicate request ID rejected
        assertFalse(manager.recordAdRequest("req-1", UnityAdsConfig.REWARDED_AD_UNIT_ID, "REWARDED"))

        // Impression recorded once; duplicate start callback ignored
        assertTrue(manager.recordAdImpression("req-1"))
        assertFalse(manager.recordAdImpression("req-1"))

        // Reward granted once; duplicate reward transaction rejected
        assertTrue(manager.grantRewardOnce("reward_req-1", "req-1", UnityAdsConfig.REWARDED_AD_UNIT_ID))
        assertFalse(manager.grantRewardOnce("reward_req-1", "req-1", UnityAdsConfig.REWARDED_AD_UNIT_ID))
        assertFalse(manager.grantRewardOnce("reward_req-1_second", "req-1", UnityAdsConfig.REWARDED_AD_UNIT_ID))

        val stats = manager.statisticsFlow.first()
        assertEquals(1, stats.totalAdRequests)
        assertEquals(1, stats.adsToday)
        assertEquals(1, stats.totalAds)
        assertEquals(1, stats.rewards)
        assertEquals(1, stats.dayStreak)

        // Interstitial request counts impression, NEVER grants reward
        assertTrue(manager.recordAdRequest("req-2", UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID, "INTERSTITIAL"))
        assertTrue(manager.recordAdImpression("req-2"))
        assertFalse(manager.grantRewardOnce("reward_req-2", "req-2", UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID))

        val afterInterstitial = manager.statisticsFlow.first()
        assertEquals(2, afterInterstitial.totalAdRequests)
        assertEquals(2, afterInterstitial.adsToday)
        assertEquals(2, afterInterstitial.totalAds)
        assertEquals(1, afterInterstitial.rewards)
    }

    @Test
    fun `calendar date rollover resets only adsToday, updates streak, and preserves totalAds and rewards`() = runTest {
        val fakeDao = InMemoryStatsDao()
        var today = "2026-12-11"
        val manager = StatisticsManager(
            statsDao = fakeDao,
            dateProvider = { today }
        )

        manager.syncCalendarDate()
        manager.recordAdRequest("req-1", UnityAdsConfig.REWARDED_AD_UNIT_ID, "REWARDED")
        manager.recordAdImpression("req-1")
        manager.grantRewardOnce("reward_req-1", "req-1", UnityAdsConfig.REWARDED_AD_UNIT_ID)

        // Consecutive day -> adsToday resets to 0, streak becomes 2, totalAds & rewards preserved
        today = "2026-12-12"
        val nextDay = manager.syncCalendarDate()
        assertEquals(0, nextDay.adsToday)
        assertEquals(1, nextDay.totalAds)
        assertEquals(1, nextDay.rewards)
        assertEquals(2, nextDay.dayStreak)

        // Gap of 3 days -> streak resets to 1, totalAds & rewards preserved
        today = "2026-12-15"
        val afterGap = manager.syncCalendarDate()
        assertEquals(0, afterGap.adsToday)
        assertEquals(1, afterGap.totalAds)
        assertEquals(1, afterGap.rewards)
        assertEquals(1, afterGap.dayStreak)
    }

    private class InMemoryStatsDao : StatsDao {
        private val statsFlow = MutableStateFlow<UserStatsEntity?>(null)
        private val requests = LinkedHashMap<String, AdRequestEntity>()
        private val rewards = LinkedHashMap<String, RewardTransactionEntity>()

        override fun observeStats(id: Int): Flow<UserStatsEntity?> = statsFlow

        override suspend fun getStatsOnce(id: Int): UserStatsEntity? = statsFlow.value

        override suspend fun upsertStats(stats: UserStatsEntity) {
            statsFlow.value = stats
        }

        override suspend fun insertAdRequest(request: AdRequestEntity): Long {
            if (requests.containsKey(request.requestId)) return -1L
            requests[request.requestId] = request
            return requests.size.toLong()
        }

        override suspend fun getAdRequest(requestId: String): AdRequestEntity? = requests[requestId]

        override suspend fun updateAdRequestStatus(requestId: String, status: String) {
            requests[requestId]?.let { requests[requestId] = it.copy(status = status) }
        }

        override suspend fun markImpressionIfNotRecorded(requestId: String, status: String): Int {
            val existing = requests[requestId] ?: return 0
            if (existing.impressionRecorded) return 0
            requests[requestId] = existing.copy(status = status, impressionRecorded = true)
            return 1
        }

        override suspend fun insertRewardTransaction(transaction: RewardTransactionEntity): Long {
            if (rewards.containsKey(transaction.transactionId)) return -1L
            if (rewards.values.any { it.requestId == transaction.requestId }) return -1L
            rewards[transaction.transactionId] = transaction
            return rewards.size.toLong()
        }

        override suspend fun countAdRequests(): Int = requests.size

        override suspend fun countRewardTransactions(): Int = rewards.size
    }
}
