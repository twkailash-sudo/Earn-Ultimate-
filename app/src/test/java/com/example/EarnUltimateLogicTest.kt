package com.example

import android.app.Activity
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ads.AdSessionPhase
import com.example.ads.UnityAdsConfig
import com.example.ads.UnityAdsGateway
import com.example.ads.UnityAdsManager
import com.example.data.local.EarnUltimateDatabase
import com.example.stats.StatisticsManager
import com.unity3d.ads.IUnityAdsInitializationListener
import com.unity3d.ads.IUnityAdsLoadListener
import com.unity3d.ads.IUnityAdsShowListener
import com.unity3d.ads.UnityAds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EarnUltimateLogicTest {

    private lateinit var context: Context
    private lateinit var database: EarnUltimateDatabase
    private var currentDate = "2026-12-11"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, EarnUltimateDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `app branding and Unity Ads configuration match specification`() {
        assertEquals("EARN ULTIMATE", context.getString(R.string.app_name))
        assertEquals("800490832", UnityAdsConfig.GAME_ID)
        assertEquals("BP_Rewarded_Android", UnityAdsConfig.REWARDED_AD_UNIT_ID)
        assertEquals("BP_Interstitial_Android", UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID)
    }

    @Test
    fun `one rewarded request produces at most one show, one impression, and one reward`() = runTest {
        val testDispatcher = UnconfinedTestDispatcher(testScheduler)
        val statsManager = StatisticsManager(
            statsDao = database.statsDao(),
            dateProvider = { currentDate }
        )
        val gateway = FakeUnityAdsGateway()
        val manager = UnityAdsManager(
            appContext = context,
            statisticsManager = statsManager,
            isInternetAvailableProvider = { true },
            gateway = gateway,
            scope = TestScope(testDispatcher),
            mainThreadRunner = { it() },
            enableAutoPreload = false
        )

        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        manager.initializeSdk()
        gateway.initListener?.onInitializationComplete()

        // First click creates exactly one load request
        manager.requestAndShowRewardedAd(activity)
        // Duplicate click while loading is blocked
        manager.requestAndShowRewardedAd(activity)
        assertEquals(1, gateway.loadCallCount)
        assertEquals(UnityAdsConfig.REWARDED_AD_UNIT_ID, gateway.lastLoadedPlacement)

        // Duplicate load callbacks never show twice
        gateway.loadListeners[UnityAdsConfig.REWARDED_AD_UNIT_ID]
            ?.onUnityAdsAdLoaded(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.loadListeners[UnityAdsConfig.REWARDED_AD_UNIT_ID]
            ?.onUnityAdsAdLoaded(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        assertEquals(1, gateway.showCallCount)
        assertEquals(AdSessionPhase.SHOWING, manager.uiState.value.phase)

        // Duplicate start callbacks count at most 1 impression
        gateway.showListener?.onUnityAdsShowStart(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.showListener?.onUnityAdsShowStart(UnityAdsConfig.REWARDED_AD_UNIT_ID)

        // Duplicate completion callbacks grant at most 1 reward
        gateway.showListener?.onUnityAdsShowComplete(
            UnityAdsConfig.REWARDED_AD_UNIT_ID,
            UnityAds.UnityAdsShowCompletionState.COMPLETED
        )
        gateway.showListener?.onUnityAdsShowComplete(
            UnityAdsConfig.REWARDED_AD_UNIT_ID,
            UnityAds.UnityAdsShowCompletionState.COMPLETED
        )

        val stats = statsManager.statisticsFlow.first()
        assertEquals(1, stats.totalAdRequests)
        assertEquals(1, stats.adsToday)
        assertEquals(1, stats.totalAds)
        assertEquals(1, stats.rewards)
        assertEquals(AdSessionPhase.IDLE, manager.uiState.value.phase)
    }

    @Test
    fun `skipped rewarded ad and interstitial ad never grant rewards`() = runTest {
        val testDispatcher = UnconfinedTestDispatcher(testScheduler)
        val statsManager = StatisticsManager(
            statsDao = database.statsDao(),
            dateProvider = { currentDate }
        )
        val gateway = FakeUnityAdsGateway()
        val manager = UnityAdsManager(
            appContext = context,
            statisticsManager = statsManager,
            isInternetAvailableProvider = { true },
            gateway = gateway,
            scope = TestScope(testDispatcher),
            mainThreadRunner = { it() },
            enableAutoPreload = false
        )
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        manager.initializeSdk()
        gateway.initListener?.onInitializationComplete()

        // 1. Skipped Rewarded Ad -> impression counted, 0 reward
        manager.requestAndShowRewardedAd(activity)
        gateway.loadListeners[UnityAdsConfig.REWARDED_AD_UNIT_ID]
            ?.onUnityAdsAdLoaded(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.showListener?.onUnityAdsShowStart(UnityAdsConfig.REWARDED_AD_UNIT_ID)
        gateway.showListener?.onUnityAdsShowComplete(
            UnityAdsConfig.REWARDED_AD_UNIT_ID,
            UnityAds.UnityAdsShowCompletionState.SKIPPED
        )

        // 2. Completed Interstitial Ad -> impression counted, 0 reward
        manager.requestAndShowInterstitialAd(activity)
        gateway.loadListeners[UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID]
            ?.onUnityAdsAdLoaded(UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID)
        gateway.showListener?.onUnityAdsShowStart(UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID)
        gateway.showListener?.onUnityAdsShowComplete(
            UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID,
            UnityAds.UnityAdsShowCompletionState.COMPLETED
        )

        val stats = statsManager.statisticsFlow.first()
        assertEquals(2, stats.totalAdRequests)
        assertEquals(2, stats.adsToday)
        assertEquals(2, stats.totalAds)
        assertEquals(0, stats.rewards)
    }

    @Test
    fun `failed load does not auto-retry and counts zero impressions`() = runTest {
        val testDispatcher = UnconfinedTestDispatcher(testScheduler)
        val statsManager = StatisticsManager(
            statsDao = database.statsDao(),
            dateProvider = { currentDate }
        )
        val gateway = FakeUnityAdsGateway()
        val manager = UnityAdsManager(
            appContext = context,
            statisticsManager = statsManager,
            isInternetAvailableProvider = { true },
            gateway = gateway,
            scope = TestScope(testDispatcher),
            mainThreadRunner = { it() },
            enableAutoPreload = false
        )
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        manager.initializeSdk()
        gateway.initListener?.onInitializationComplete()

        manager.requestAndShowRewardedAd(activity)
        gateway.loadListeners[UnityAdsConfig.REWARDED_AD_UNIT_ID]?.onUnityAdsFailedToLoad(
            UnityAdsConfig.REWARDED_AD_UNIT_ID,
            UnityAds.UnityAdsLoadError.NO_FILL,
            "No fill"
        )

        assertEquals(1, gateway.loadCallCount)
        assertEquals(0, gateway.showCallCount)
        assertFalse(manager.uiState.value.isBusy)

        val stats = statsManager.statisticsFlow.first()
        assertEquals(1, stats.totalAdRequests)
        assertEquals(0, stats.adsToday)
        assertEquals(0, stats.totalAds)
        assertEquals(0, stats.rewards)
    }

    @Test
    fun `calendar date change resets only adsToday, increments streak, and preserves totals`() = runTest {
        val statsManager = StatisticsManager(
            statsDao = database.statsDao(),
            dateProvider = { currentDate }
        )
        statsManager.syncCalendarDate()
        assertTrue(statsManager.recordAdRequest("req-1", UnityAdsConfig.REWARDED_AD_UNIT_ID, "REWARDED"))
        assertTrue(statsManager.recordAdImpression("req-1"))
        assertTrue(statsManager.grantRewardOnce("reward_req-1", "req-1", UnityAdsConfig.REWARDED_AD_UNIT_ID))

        // Duplicate reward transaction with same requestId is permanently rejected
        assertFalse(statsManager.grantRewardOnce("reward_req-1_dup", "req-1", UnityAdsConfig.REWARDED_AD_UNIT_ID))

        // Advance to next consecutive day
        currentDate = "2026-12-12"
        val rolledNextDay = statsManager.syncCalendarDate()
        assertEquals(0, rolledNextDay.adsToday)
        assertEquals(1, rolledNextDay.totalAds)
        assertEquals(1, rolledNextDay.rewards)
        assertEquals(2, rolledNextDay.dayStreak)

        // Advance 3 days later -> streak resets to 1, totals remain intact
        currentDate = "2026-12-15"
        val rolledGap = statsManager.syncCalendarDate()
        assertEquals(0, rolledGap.adsToday)
        assertEquals(1, rolledGap.totalAds)
        assertEquals(1, rolledGap.rewards)
        assertEquals(1, rolledGap.dayStreak)
    }

    private class FakeUnityAdsGateway : UnityAdsGateway {
        var initialized = false
        var loadCallCount = 0
        var showCallCount = 0
        var lastLoadedPlacement: String? = null
        var initListener: IUnityAdsInitializationListener? = null
        val loadListeners = mutableMapOf<String, IUnityAdsLoadListener>()
        var showListener: IUnityAdsShowListener? = null

        override fun isInitialized(): Boolean = initialized

        override fun applyPrivacyConsent(context: Context, consentGranted: Boolean) = Unit

        override fun initialize(
            context: Context,
            gameId: String,
            testMode: Boolean,
            listener: IUnityAdsInitializationListener
        ) {
            initListener = object : IUnityAdsInitializationListener {
                override fun onInitializationComplete() {
                    initialized = true
                    listener.onInitializationComplete()
                }

                override fun onInitializationFailed(
                    error: UnityAds.UnityAdsInitializationError,
                    message: String
                ) {
                    initialized = false
                    listener.onInitializationFailed(error, message)
                }
            }
        }

        override fun load(
            placementId: String,
            listener: IUnityAdsLoadListener
        ) {
            loadCallCount++
            lastLoadedPlacement = placementId
            loadListeners[placementId] = listener
        }

        override fun show(
            activity: Activity,
            placementId: String,
            listener: IUnityAdsShowListener
        ) {
            showCallCount++
            showListener = listener
        }
    }
}
