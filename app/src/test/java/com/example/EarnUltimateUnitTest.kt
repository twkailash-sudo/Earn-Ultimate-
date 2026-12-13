package com.example

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.example.ads.AdFormat
import com.example.ads.AdSessionPhase
import com.example.ads.UnityAdsConfig
import com.example.ads.UnityAdsGateway
import com.example.ads.UnityAdsManager
import com.example.data.local.AdRequestEntity
import com.example.data.local.RewardTransactionEntity
import com.example.data.local.StatsDao
import com.example.data.local.UserStatsEntity
import com.example.stats.StatisticsManager
import com.unity3d.ads.IUnityAdsInitializationListener
import com.unity3d.ads.IUnityAdsLoadListener
import com.unity3d.ads.IUnityAdsShowListener
import com.unity3d.ads.UnityAds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EarnUltimateUnitTest {

    private val stubContext: Context = ContextWrapper(null)
    private val stubActivity: Activity = Activity()

    private fun createManager(
        scope: TestScope,
        dao: InMemoryStatsDao,
        gateway: RecordingUnityAdsGateway,
        online: () -> Boolean = { true },
        enableAutoPreload: Boolean = false,
        clockMs: () -> Long = { 1_700_000_000_000L },
        dateProvider: () -> String = { "2026-12-12" }
    ): Pair<UnityAdsManager, StatisticsManager> {
        val statsManager = StatisticsManager(
            statsDao = dao,
            dateProvider = dateProvider,
            timeMillisProvider = clockMs
        )
        val manager = UnityAdsManager(
            appContext = stubContext,
            statisticsManager = statsManager,
            isInternetAvailableProvider = online,
            gateway = gateway,
            scope = scope,
            mainThreadRunner = { it() },
            enableAutoPreload = enableAutoPreload,
            timeMillisProvider = clockMs,
            isActivityValid = { it != null }
        )
        return manager to statsManager
    }

    @Test
    fun `unity ads configuration values match exact direct SDK specification`() {
        assertEquals("800490832", UnityAdsConfig.GAME_ID)
        assertEquals("BP_Rewarded_Android", UnityAdsConfig.REWARDED_AD_UNIT_ID)
        assertEquals("BP_Interstitial_Android", UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID)
        assertEquals("@Selflearning69", UnityAdsConfig.TELEGRAM_HANDLE)
        assertFalse(UnityAdsConfig.TEST_MODE)
    }

    @Test
    fun `TEST 1 - one button click generates exactly one load request saved before UnityAds load`() = runTest {
        val dao = InMemoryStatsDao()
        val gateway = RecordingUnityAdsGateway(onLoadCalled = {
            // Assert DB already persisted the request BEFORE UnityAds.load() executes!
            assertEquals(1, dao.storedRequestCount)
        })
        val (manager, statsManager) = createManager(TestScope(UnconfinedTestDispatcher(testScheduler)), dao, gateway)

        manager.initializeSdk()
        gateway.completeInit()

        manager.requestAndShowRewardedAd(stubActivity)

        assertEquals(1, gateway.loadCalls.size)
        assertEquals(UnityAdsConfig.REWARDED_AD_UNIT_ID, gateway.loadCalls.single())
        assertEquals(1, statsManager.statisticsFlow.first().totalAdRequests)
    }

    @Test
    fun `TEST 2 - rapid double taps do not generate duplicate requests`() = runTest {
        val dao = InMemoryStatsDao()
        val gateway = RecordingUnityAdsGateway()
        val (manager, statsManager) = createManager(TestScope(UnconfinedTestDispatcher(testScheduler)), dao, gateway)

        manager.initializeSdk()
        gateway.completeInit()

        manager.requestAndShowRewardedAd(stubActivity)
        manager.requestAndShowRewardedAd(stubActivity)
        manager.requestAndShowRewardedAd(stubActivity)

        assertEquals(1, gateway.loadCalls.size)
        assertEquals(1, statsManager.statisticsFlow.first().totalAdRequests)
    }

    @Test
    fun `TEST 3 - one successful load generates at most one show`() = runTest {
        val dao = InMemoryStatsDao()
        val gateway = RecordingUnityAdsGateway()
        val (manager, _) = createManager(TestScope(UnconfinedTestDispatcher(testScheduler)), dao, gateway)

        manager.initializeSdk()
        gateway.completeInit()

        manager.requestAndShowRewardedAd(stubActivity)
        gateway.deliverLoaded(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        // Duplicate load callback must never trigger a second show
        gateway.deliverLoaded(UnityAdsConfig.REWARDED_AD_UNIT_ID)

        assertEquals(1, gateway.showCalls.size)
        assertEquals(AdSessionPhase.SHOWING, manager.uiState.value.phase)
    }

    @Test
    fun `TEST 4 - one request cannot generate two impressions`() = runTest {
        val dao = InMemoryStatsDao()
        val gateway = RecordingUnityAdsGateway()
        val (manager, statsManager) = createManager(TestScope(UnconfinedTestDispatcher(testScheduler)), dao, gateway)

        manager.initializeSdk()
        gateway.completeInit()

        manager.requestAndShowRewardedAd(stubActivity)
        gateway.deliverLoaded(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.deliverShowStart(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        // Duplicate show start callback must be ignored
        gateway.deliverShowStart(UnityAdsConfig.REWARDED_AD_UNIT_ID)

        val stats = statsManager.statisticsFlow.first()
        assertEquals(1, stats.adsToday)
        assertEquals(1, stats.totalAds)
    }

    @Test
    fun `TEST 5 - failed load generates zero impressions, zero shows, no auto retry, and enforces 30s cooldown`() = runTest {
        var now = 100_000L
        val dao = InMemoryStatsDao()
        val gateway = RecordingUnityAdsGateway()
        val (manager, statsManager) = createManager(
            scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
            dao = dao,
            gateway = gateway,
            clockMs = { now }
        )

        manager.initializeSdk()
        gateway.completeInit()

        manager.requestAndShowRewardedAd(stubActivity)
        gateway.deliverLoadFailed(
            UnityAdsConfig.REWARDED_AD_UNIT_ID,
            UnityAds.UnityAdsLoadError.NO_FILL,
            "No fill"
        )

        assertEquals(1, gateway.loadCalls.size)
        assertEquals(0, gateway.showCalls.size)
        assertFalse(manager.uiState.value.isBusy)

        val stats = statsManager.statisticsFlow.first()
        assertEquals(1, stats.totalAdRequests)
        assertEquals(0, stats.adsToday)
        assertEquals(0, stats.totalAds)
        assertEquals(0, stats.rewards)

        // Tap within 30s cooldown is blocked (no second UnityAds.load)
        now += 10_000L
        manager.requestAndShowRewardedAd(stubActivity)
        assertEquals(1, gateway.loadCalls.size)

        // Tap after 30s cooldown expires is allowed again
        now += 25_000L
        manager.requestAndShowRewardedAd(stubActivity)
        assertEquals(2, gateway.loadCalls.size)
    }

    @Test
    fun `TEST 6 - failed show generates zero impressions and zero rewards`() = runTest {
        val dao = InMemoryStatsDao()
        val gateway = RecordingUnityAdsGateway()
        val (manager, statsManager) = createManager(TestScope(UnconfinedTestDispatcher(testScheduler)), dao, gateway)

        manager.initializeSdk()
        gateway.completeInit()

        manager.requestAndShowRewardedAd(stubActivity)
        gateway.deliverLoaded(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.deliverShowFailed(
            UnityAdsConfig.REWARDED_AD_UNIT_ID,
            UnityAds.UnityAdsShowError.VIDEO_PLAYER_ERROR,
            "Player failed"
        )

        val stats = statsManager.statisticsFlow.first()
        assertEquals(1, stats.totalAdRequests)
        assertEquals(0, stats.adsToday)
        assertEquals(0, stats.totalAds)
        assertEquals(0, stats.rewards)
        assertFalse(manager.uiState.value.isShowingAd)
    }

    @Test
    fun `TEST 7 - one completed rewarded ad grants exactly one reward and skipped grants zero`() = runTest {
        val dao = InMemoryStatsDao()
        val gateway = RecordingUnityAdsGateway()
        val (manager, statsManager) = createManager(TestScope(UnconfinedTestDispatcher(testScheduler)), dao, gateway)

        manager.initializeSdk()
        gateway.completeInit()

        // Completed rewarded ad
        manager.requestAndShowRewardedAd(stubActivity)
        gateway.deliverLoaded(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.deliverShowStart(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.deliverShowComplete(
            UnityAdsConfig.REWARDED_AD_UNIT_ID,
            UnityAds.UnityAdsShowCompletionState.COMPLETED
        )
        // Duplicate completion callback must not double-grant reward
        gateway.deliverShowComplete(
            UnityAdsConfig.REWARDED_AD_UNIT_ID,
            UnityAds.UnityAdsShowCompletionState.COMPLETED
        )

        // Skipped rewarded ad
        manager.requestAndShowRewardedAd(stubActivity)
        gateway.deliverLoaded(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.deliverShowStart(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.deliverShowComplete(
            UnityAdsConfig.REWARDED_AD_UNIT_ID,
            UnityAds.UnityAdsShowCompletionState.SKIPPED
        )

        val stats = statsManager.statisticsFlow.first()
        assertEquals(2, stats.totalAdRequests)
        assertEquals(2, stats.adsToday)
        assertEquals(2, stats.totalAds)
        assertEquals(1, stats.rewards)
    }

    @Test
    fun `TEST 8 - interstitial ads grant zero rewards even when completed`() = runTest {
        val dao = InMemoryStatsDao()
        val gateway = RecordingUnityAdsGateway()
        val (manager, statsManager) = createManager(TestScope(UnconfinedTestDispatcher(testScheduler)), dao, gateway)

        manager.initializeSdk()
        gateway.completeInit()

        manager.requestAndShowInterstitialAd(stubActivity)
        gateway.deliverLoaded(UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID)
        gateway.deliverShowStart(UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID)
        gateway.deliverShowComplete(
            UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID,
            UnityAds.UnityAdsShowCompletionState.COMPLETED
        )

        val stats = statsManager.statisticsFlow.first()
        assertEquals(1, stats.totalAdRequests)
        assertEquals(1, stats.adsToday)
        assertEquals(1, stats.totalAds)
        assertEquals(0, stats.rewards)
    }

    @Test
    fun `TEST 9 - database failure prevents UnityAds load call`() = runTest {
        val failingDao = InMemoryStatsDao(failNextInsert = true)
        val gateway = RecordingUnityAdsGateway()
        val (manager, statsManager) = createManager(
            TestScope(UnconfinedTestDispatcher(testScheduler)),
            failingDao,
            gateway
        )

        manager.initializeSdk()
        gateway.completeInit()

        manager.requestAndShowRewardedAd(stubActivity)

        assertEquals(0, gateway.loadCalls.size)
        assertEquals(0, gateway.showCalls.size)
        assertEquals(0, statsManager.statisticsFlow.first().totalAdRequests)
        assertFalse(manager.uiState.value.isBusy)
    }

    @Test
    fun `TEST 10 - preload on init and auto-reload on show complete work independently without retry loops on load failure`() = runTest {
        val dao = InMemoryStatsDao()
        val gateway = RecordingUnityAdsGateway()
        val (manager, statsManager) = createManager(
            scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
            dao = dao,
            gateway = gateway,
            enableAutoPreload = true
        )

        manager.initializeSdk()
        gateway.completeInit()

        // Both placements preload independently on init
        assertEquals(2, gateway.loadCalls.size)
        assertTrue(manager.uiState.value.isRewardedLoading)
        assertTrue(manager.uiState.value.isInterstitialLoading)
        assertEquals(2, statsManager.statisticsFlow.first().totalAdRequests)

        // Rewarded finishes loading while Interstitial fails -> NO infinite retry loop for Interstitial!
        gateway.deliverLoaded(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.deliverLoadFailed(
            UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID,
            UnityAds.UnityAdsLoadError.NO_FILL,
            "No fill"
        )
        assertTrue(manager.uiState.value.isRewardedReady)
        assertFalse(manager.uiState.value.isInterstitialReady)
        assertFalse(manager.uiState.value.isInterstitialLoading)
        assertEquals(2, gateway.loadCalls.size)

        // User taps Rewarded -> shows immediately without triggering a new load first
        manager.requestAndShowRewardedAd(stubActivity)
        assertEquals(1, gateway.showCalls.size)
        assertEquals(2, gateway.loadCalls.size)
        assertFalse(manager.uiState.value.isRewardedReady)
        assertTrue(manager.uiState.value.isShowingAd)

        // Show starts and completes -> grants 1 reward and automatically preloads next Rewarded ad
        gateway.deliverShowStart(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.deliverShowComplete(
            UnityAdsConfig.REWARDED_AD_UNIT_ID,
            UnityAds.UnityAdsShowCompletionState.COMPLETED
        )

        assertEquals(3, gateway.loadCalls.size)
        assertTrue(manager.uiState.value.isRewardedLoading)
        val stats = statsManager.statisticsFlow.first()
        assertEquals(3, stats.totalAdRequests)
        assertEquals(1, stats.adsToday)
        assertEquals(1, stats.totalAds)
        assertEquals(1, stats.rewards)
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

    private class RecordingUnityAdsGateway(
        private val onLoadCalled: () -> Unit = {}
    ) : UnityAdsGateway {
        var initialized = false
        val loadCalls = mutableListOf<String>()
        val showCalls = mutableListOf<String>()
        private var initListener: IUnityAdsInitializationListener? = null
        private val loadListeners = mutableMapOf<String, IUnityAdsLoadListener>()
        private val showListeners = mutableMapOf<String, IUnityAdsShowListener>()

        override fun isInitialized(): Boolean = initialized

        override fun applyPrivacyConsent(context: Context, consentGranted: Boolean) = Unit

        override fun initialize(
            context: Context,
            gameId: String,
            testMode: Boolean,
            listener: IUnityAdsInitializationListener
        ) {
            initListener = listener
        }

        override fun load(placementId: String, listener: IUnityAdsLoadListener) {
            onLoadCalled()
            loadCalls.add(placementId)
            loadListeners[placementId] = listener
        }

        override fun show(activity: Activity, placementId: String, listener: IUnityAdsShowListener) {
            showCalls.add(placementId)
            showListeners[placementId] = listener
        }

        fun completeInit() {
            initialized = true
            initListener?.onInitializationComplete()
        }

        fun deliverLoaded(placementId: String) {
            loadListeners[placementId]?.onUnityAdsAdLoaded(placementId)
        }

        fun deliverLoadFailed(
            placementId: String,
            error: UnityAds.UnityAdsLoadError,
            message: String
        ) {
            loadListeners[placementId]?.onUnityAdsFailedToLoad(placementId, error, message)
        }

        fun deliverShowStart(placementId: String) {
            showListeners[placementId]?.onUnityAdsShowStart(placementId)
        }

        fun deliverShowComplete(
            placementId: String,
            state: UnityAds.UnityAdsShowCompletionState
        ) {
            showListeners[placementId]?.onUnityAdsShowComplete(placementId, state)
        }

        fun deliverShowFailed(
            placementId: String,
            error: UnityAds.UnityAdsShowError,
            message: String
        ) {
            showListeners[placementId]?.onUnityAdsShowFailure(placementId, error, message)
        }
    }

    private class InMemoryStatsDao(
        private val failNextInsert: Boolean = false
    ) : StatsDao {
        private val statsFlow = MutableStateFlow<UserStatsEntity?>(null)
        private val requests = LinkedHashMap<String, AdRequestEntity>()
        private val rewards = LinkedHashMap<String, RewardTransactionEntity>()
        private var failedOnce = false

        val storedRequestCount: Int get() = requests.size

        override fun observeStats(id: Int): Flow<UserStatsEntity?> = statsFlow

        override suspend fun getStatsOnce(id: Int): UserStatsEntity? = statsFlow.value

        override suspend fun upsertStats(stats: UserStatsEntity) {
            statsFlow.value = stats
        }

        override suspend fun insertAdRequest(request: AdRequestEntity): Long {
            if (failNextInsert && !failedOnce) {
                failedOnce = true
                throw IllegalStateException("Simulated Room write error")
            }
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
