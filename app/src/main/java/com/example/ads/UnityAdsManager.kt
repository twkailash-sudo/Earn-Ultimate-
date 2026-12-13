package com.example.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.StringRes
import com.example.R
import com.example.stats.StatisticsManager
import com.unity3d.ads.IUnityAdsInitializationListener
import com.unity3d.ads.IUnityAdsLoadListener
import com.unity3d.ads.IUnityAdsShowListener
import com.unity3d.ads.UnityAds
import com.unity3d.ads.UnityAdsShowOptions
import com.unity3d.ads.metadata.MetaData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.lang.ref.WeakReference
import java.util.UUID

enum class AdFormat {
    REWARDED,
    INTERSTITIAL
}

enum class SdkInitState {
    NOT_INITIALIZED,
    INITIALIZING,
    INITIALIZED,
    FAILED
}

enum class AdSessionPhase {
    IDLE,
    LOADING,
    SHOWING
}

data class AdManagerUiState(
    val sdkInitState: SdkInitState = SdkInitState.NOT_INITIALIZED,
    val phase: AdSessionPhase = AdSessionPhase.IDLE,
    val activeFormat: AdFormat? = null,
    val activeRequestId: String? = null,
    val isRewardedReady: Boolean = false,
    val isInterstitialReady: Boolean = false,
    val isRewardedLoading: Boolean = false,
    val isInterstitialLoading: Boolean = false,
    val isShowingAd: Boolean = false,
    val testMode: Boolean = UnityAdsConfig.TEST_MODE
) {
    val isBusy: Boolean get() = isShowingAd || phase != AdSessionPhase.IDLE

    fun isButtonLoading(format: AdFormat): Boolean = when (format) {
        AdFormat.REWARDED -> !isShowingAd && phase == AdSessionPhase.LOADING && activeFormat == AdFormat.REWARDED
        AdFormat.INTERSTITIAL -> !isShowingAd && phase == AdSessionPhase.LOADING && activeFormat == AdFormat.INTERSTITIAL
    }

    fun isButtonShowing(format: AdFormat): Boolean =
        isShowingAd && activeFormat == format

    fun isButtonEnabled(format: AdFormat): Boolean {
        if (isShowingAd) return false
        return !(phase == AdSessionPhase.LOADING && activeFormat == format)
    }
}

data class AdFeedbackEvent(
    @StringRes val messageResId: Int,
    val isError: Boolean,
    val isRewardSuccess: Boolean = false
)

/**
 * Abstraction over direct Unity Ads SDK static calls so production uses the real Unity Ads SDK
 * directly (without bidding objectId) while JVM unit tests can verify every state transition.
 */
interface UnityAdsGateway {
    fun isInitialized(): Boolean
    fun applyPrivacyConsent(context: Context, consentGranted: Boolean)
    fun initialize(
        context: Context,
        gameId: String,
        testMode: Boolean,
        listener: IUnityAdsInitializationListener
    )

    fun load(
        placementId: String,
        listener: IUnityAdsLoadListener
    )

    fun show(
        activity: Activity,
        placementId: String,
        listener: IUnityAdsShowListener
    )
}

class RealUnityAdsGateway : UnityAdsGateway {
    override fun isInitialized(): Boolean = try {
        UnityAds.isInitialized
    } catch (_: Throwable) {
        false
    }

    override fun applyPrivacyConsent(context: Context, consentGranted: Boolean) {
        try {
            val gdprMetaData = MetaData(context.applicationContext)
            gdprMetaData["gdpr.consent"] = consentGranted
            gdprMetaData.commit()

            val privacyMetaData = MetaData(context.applicationContext)
            privacyMetaData["privacy.consent"] = consentGranted
            privacyMetaData.commit()
        } catch (t: Throwable) {
            safeLogWarn("Unable to commit Unity Ads privacy metadata: ${t.message}")
        }
    }

    override fun initialize(
        context: Context,
        gameId: String,
        testMode: Boolean,
        listener: IUnityAdsInitializationListener
    ) {
        val appCtx = context.applicationContext
        try {
            File(appCtx.cacheDir, "WebView/Default/HTTP Cache/Code Cache/wasm").mkdirs()
        } catch (_: Throwable) {
            // Best-effort cache directory preparation
        }
        try {
            androidx.startup.AppInitializer.getInstance(appCtx)
                .initializeComponent(com.unity3d.services.core.configuration.AdsSdkInitializer::class.java)
        } catch (t: Throwable) {
            safeLogWarn("AdsSdkInitializer manual init note: ${t.message}")
        }
        UnityAds.initialize(appCtx, gameId, testMode, listener)
    }

    override fun load(
        placementId: String,
        listener: IUnityAdsLoadListener
    ) {
        // Direct Unity Ads placement load without server-side bidding objectId
        UnityAds.load(placementId, listener)
    }

    override fun show(
        activity: Activity,
        placementId: String,
        listener: IUnityAdsShowListener
    ) {
        // Direct Unity Ads placement show without server-side bidding objectId
        UnityAds.show(activity, placementId, UnityAdsShowOptions(), listener)
    }

    private fun safeLogWarn(message: String) {
        try {
            Log.w(TAG, message)
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val TAG = "RealUnityAdsGateway"
    }
}

/**
 * Direct Unity Ads SDK manager with:
 * - Database-first request recording: every load generates a unique requestId, awaits Room persistence,
 *   and aborts UnityAds.load() if Room persistence fails or rejects a duplicate.
 * - Independent per-placement ready/loading state for Rewarded and Interstitial placements.
 * - Automatic background preloading on SDK init and after ad show completion/failure (never on load failure).
 * - Strict 1-request = max-1-show = max-1-impression = max-1-reward state machine.
 * - 30-second cooldown after a user-facing load failure to prevent repeated accidental spam requests.
 * - Structured Logcat diagnostics for every ad lifecycle stage.
 */
class UnityAdsManager(
    private val appContext: Context,
    private val statisticsManager: StatisticsManager,
    private val isInternetAvailableProvider: () -> Boolean,
    private val gateway: UnityAdsGateway = RealUnityAdsGateway(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val mainThreadRunner: (() -> Unit) -> Unit = { block ->
        val mainLooper = Looper.getMainLooper()
        if (Looper.myLooper() == mainLooper) {
            block()
        } else {
            Handler(mainLooper).post(block)
        }
    },
    private val gameId: String = UnityAdsConfig.GAME_ID,
    private val rewardedAdUnitId: String = UnityAdsConfig.REWARDED_AD_UNIT_ID,
    private val interstitialAdUnitId: String = UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID,
    private val testMode: Boolean = UnityAdsConfig.TEST_MODE,
    private val enableAutoPreload: Boolean = true,
    private val failureCooldownMs: Long = DEFAULT_FAILURE_COOLDOWN_MS,
    private val timeMillisProvider: () -> Long = { System.currentTimeMillis() },
    private val requestIdGenerator: () -> String = { UUID.randomUUID().toString() },
    private val isActivityValid: (Activity?) -> Boolean = { it != null && !it.isFinishing && !it.isDestroyed }
) {

    private enum class SlotStatus {
        IDLE,
        LOADING,
        READY,
        SHOWING
    }

    private data class PlacementSlot(
        val format: AdFormat,
        val placementId: String,
        var status: SlotStatus = SlotStatus.IDLE,
        var requestId: String? = null,
        var hasLoaded: Boolean = false,
        var hasShown: Boolean = false,
        var hasStartedImpression: Boolean = false,
        var hasCompleted: Boolean = false,
        var rewardGranted: Boolean = false,
        var showWhenLoaded: Boolean = false,
        var pendingActivityRef: WeakReference<Activity>? = null,
        var lastFailureTimestampMs: Long = 0L
    )

    private val lock = Any()
    private val rewardedSlot = PlacementSlot(AdFormat.REWARDED, rewardedAdUnitId)
    private val interstitialSlot = PlacementSlot(AdFormat.INTERSTITIAL, interstitialAdUnitId)
    private val pendingInitShowRequests = mutableMapOf<AdFormat, WeakReference<Activity>>()

    @Volatile
    private var pendingConsentGranted: Boolean = true

    private val _uiState = MutableStateFlow(AdManagerUiState(testMode = testMode))
    val uiState: StateFlow<AdManagerUiState> = _uiState.asStateFlow()

    private val _feedbackEvents = MutableSharedFlow<AdFeedbackEvent>(extraBufferCapacity = 16)
    val feedbackEvents: SharedFlow<AdFeedbackEvent> = _feedbackEvents.asSharedFlow()

    private fun slotFor(format: AdFormat): PlacementSlot = when (format) {
        AdFormat.REWARDED -> rewardedSlot
        AdFormat.INTERSTITIAL -> interstitialSlot
    }

    private fun isAnySlotShowingLocked(): Boolean =
        rewardedSlot.status == SlotStatus.SHOWING || interstitialSlot.status == SlotStatus.SHOWING

    private fun publishUiStateLocked() {
        val showingSlot = when {
            rewardedSlot.status == SlotStatus.SHOWING -> rewardedSlot
            interstitialSlot.status == SlotStatus.SHOWING -> interstitialSlot
            else -> null
        }

        val userWaitingSlot = when {
            rewardedSlot.showWhenLoaded && rewardedSlot.status == SlotStatus.LOADING -> rewardedSlot
            interstitialSlot.showWhenLoaded && interstitialSlot.status == SlotStatus.LOADING -> interstitialSlot
            pendingInitShowRequests.containsKey(AdFormat.REWARDED) -> rewardedSlot
            pendingInitShowRequests.containsKey(AdFormat.INTERSTITIAL) -> interstitialSlot
            else -> null
        }

        val currentPhase = when {
            showingSlot != null -> AdSessionPhase.SHOWING
            userWaitingSlot != null -> AdSessionPhase.LOADING
            else -> AdSessionPhase.IDLE
        }

        val activeSlot = showingSlot ?: userWaitingSlot

        _uiState.value = _uiState.value.copy(
            phase = currentPhase,
            activeFormat = activeSlot?.format,
            activeRequestId = activeSlot?.requestId,
            isRewardedReady = rewardedSlot.status == SlotStatus.READY && !rewardedSlot.hasShown,
            isInterstitialReady = interstitialSlot.status == SlotStatus.READY && !interstitialSlot.hasShown,
            isRewardedLoading = rewardedSlot.status == SlotStatus.LOADING,
            isInterstitialLoading = interstitialSlot.status == SlotStatus.LOADING,
            isShowingAd = showingSlot != null,
            testMode = testMode
        )
    }

    fun setPendingPrivacyConsent(consentGranted: Boolean) {
        pendingConsentGranted = consentGranted
    }

    fun applyPrivacyConsent(consentGranted: Boolean) {
        pendingConsentGranted = consentGranted
        mainThreadRunner {
            gateway.applyPrivacyConsent(appContext, consentGranted)
        }
    }

    fun initializeSdk() {
        synchronized(lock) {
            if (_uiState.value.sdkInitState == SdkInitState.INITIALIZING) {
                return
            }
            if (gateway.isInitialized() || _uiState.value.sdkInitState == SdkInitState.INITIALIZED) {
                _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.INITIALIZED)
                return
            }
            if (gameId.isBlank()) {
                _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.FAILED)
                emitFeedback(R.string.err_ad_invalid_config, isError = true)
                return
            }
            _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.INITIALIZING)
        }

        mainThreadRunner {
            try {
                gateway.applyPrivacyConsent(appContext, pendingConsentGranted)
                gateway.initialize(
                    context = appContext,
                    gameId = gameId,
                    testMode = testMode,
                    listener = object : IUnityAdsInitializationListener {
                        override fun onInitializationComplete() {
                            handleInitializationComplete()
                        }

                        override fun onInitializationFailed(
                            error: UnityAds.UnityAdsInitializationError,
                            message: String
                        ) {
                            handleInitializationFailed(error, message)
                        }
                    }
                )
            } catch (t: Throwable) {
                handleInitializationFailed(
                    UnityAds.UnityAdsInitializationError.INTERNAL_ERROR,
                    t.message ?: "Unexpected initialization exception"
                )
            }
        }
    }

    private fun handleInitializationComplete() {
        val queuedShowRequests: Map<AdFormat, Activity?>
        synchronized(lock) {
            _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.INITIALIZED)
            queuedShowRequests = pendingInitShowRequests.mapValues { it.value.get() }
            pendingInitShowRequests.clear()
            publishUiStateLocked()
        }

        safeLogInfo(
            "Unity Ads SDK initialized successfully (gameId=$gameId, testMode=$testMode, timestamp=${timeMillisProvider()})"
        )

        // Serve any user tap that waited for SDK initialization first
        queuedShowRequests.forEach { (format, activity) ->
            if (isActivityValid(activity)) {
                loadPlacement(format = format, showWhenLoaded = true, activity = activity)
            }
        }

        // Preload both placements independently in the background
        if (enableAutoPreload && isInternetAvailableProvider()) {
            if (!queuedShowRequests.containsKey(AdFormat.REWARDED)) {
                preloadRewardedAd()
            }
            if (!queuedShowRequests.containsKey(AdFormat.INTERSTITIAL)) {
                preloadInterstitialAd()
            }
        }
    }

    private fun handleInitializationFailed(
        error: UnityAds.UnityAdsInitializationError,
        message: String
    ) {
        val hadPendingUserTap: Boolean
        synchronized(lock) {
            _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.FAILED)
            hadPendingUserTap = pendingInitShowRequests.isNotEmpty()
            pendingInitShowRequests.clear()
            publishUiStateLocked()
        }
        safeLogError(
            "Unity Ads initialization failed (error=$error, message=$message, timestamp=${timeMillisProvider()})"
        )
        if (hadPendingUserTap) {
            emitFeedback(R.string.err_ad_init_failed, isError = true)
        }
    }

    fun preloadRewardedAd() {
        loadPlacement(format = AdFormat.REWARDED, showWhenLoaded = false, activity = null)
    }

    fun preloadInterstitialAd() {
        loadPlacement(format = AdFormat.INTERSTITIAL, showWhenLoaded = false, activity = null)
    }

    fun requestAndShowRewardedAd(activity: Activity?) {
        requestAndShowAd(activity, AdFormat.REWARDED)
    }

    fun requestAndShowInterstitialAd(activity: Activity?) {
        requestAndShowAd(activity, AdFormat.INTERSTITIAL)
    }

    private fun requestAndShowAd(activity: Activity?, format: AdFormat) {
        if (!isInternetAvailableProvider()) {
            emitFeedback(R.string.err_internet_required, isError = true)
            return
        }

        if (activity == null || !isActivityValid(activity)) {
            emitFeedback(R.string.err_activity_unavailable, isError = true)
            return
        }

        val slot = slotFor(format)
        if (gameId.isBlank() || slot.placementId.isBlank()) {
            emitFeedback(R.string.err_ad_invalid_config, isError = true)
            return
        }

        var shouldInitSdk = false
        var shouldStartLoad = false
        var showReadyRequestId: String? = null

        synchronized(lock) {
            if (isAnySlotShowingLocked()) {
                emitFeedback(R.string.err_ad_already_showing, isError = true)
                return
            }

            if (gateway.isInitialized() && _uiState.value.sdkInitState != SdkInitState.INITIALIZED) {
                _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.INITIALIZED)
            }

            when (slot.status) {
                SlotStatus.READY -> {
                    if (!slot.hasShown && slot.requestId != null) {
                        // Consume this loaded ad atomically so it can NEVER be shown twice
                        slot.hasShown = true
                        slot.status = SlotStatus.SHOWING
                        slot.showWhenLoaded = false
                        slot.pendingActivityRef = null
                        showReadyRequestId = slot.requestId
                        publishUiStateLocked()
                    } else {
                        slot.resetToIdle()
                        shouldStartLoad = true
                    }
                }

                SlotStatus.LOADING -> {
                    if (slot.showWhenLoaded) {
                        // Rapid double tap while user request is already in flight
                        emitFeedback(R.string.err_ad_in_progress, isError = true)
                    } else {
                        // Background preload is already in flight -> attach user intent to that single load
                        slot.showWhenLoaded = true
                        slot.pendingActivityRef = WeakReference(activity)
                        publishUiStateLocked()
                    }
                    return
                }

                SlotStatus.SHOWING -> {
                    emitFeedback(R.string.err_ad_already_showing, isError = true)
                    return
                }

                SlotStatus.IDLE -> {
                    // Enforce 30-second cooldown after a failed manual load request
                    val elapsedSinceFailure = timeMillisProvider() - slot.lastFailureTimestampMs
                    if (slot.lastFailureTimestampMs > 0L && elapsedSinceFailure in 0 until failureCooldownMs) {
                        emitFeedback(R.string.err_ad_not_available, isError = true)
                        return
                    }

                    when (_uiState.value.sdkInitState) {
                        SdkInitState.INITIALIZED -> {
                            shouldStartLoad = true
                        }

                        SdkInitState.INITIALIZING -> {
                            pendingInitShowRequests[format] = WeakReference(activity)
                            publishUiStateLocked()
                            return
                        }

                        SdkInitState.NOT_INITIALIZED, SdkInitState.FAILED -> {
                            pendingInitShowRequests[format] = WeakReference(activity)
                            publishUiStateLocked()
                            shouldInitSdk = true
                        }
                    }
                }
            }
        }

        showReadyRequestId?.let { reqId ->
            dispatchShowOnMainThread(activity, slot, reqId)
            return
        }

        if (shouldInitSdk) {
            initializeSdk()
            return
        }

        if (shouldStartLoad) {
            loadPlacement(format = format, showWhenLoaded = true, activity = activity)
        }
    }

    private fun loadPlacement(format: AdFormat, showWhenLoaded: Boolean, activity: Activity?) {
        if (!isInternetAvailableProvider()) {
            if (showWhenLoaded) {
                emitFeedback(R.string.err_internet_required, isError = true)
            }
            return
        }

        val slot = slotFor(format)
        if (gameId.isBlank() || slot.placementId.isBlank()) {
            if (showWhenLoaded) {
                emitFeedback(R.string.err_ad_invalid_config, isError = true)
            }
            return
        }

        val requestId: String = synchronized(lock) {
            if (gateway.isInitialized() && _uiState.value.sdkInitState != SdkInitState.INITIALIZED) {
                _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.INITIALIZED)
            }
            if (_uiState.value.sdkInitState != SdkInitState.INITIALIZED) {
                return
            }
            if (slot.status != SlotStatus.IDLE) {
                return
            }

            val newRequestId = requestIdGenerator()
            slot.status = SlotStatus.LOADING
            slot.requestId = newRequestId
            slot.hasLoaded = false
            slot.hasShown = false
            slot.hasStartedImpression = false
            slot.hasCompleted = false
            slot.rewardGranted = false
            slot.showWhenLoaded = showWhenLoaded
            slot.pendingActivityRef = activity?.let { WeakReference(it) }
            publishUiStateLocked()
            newRequestId
        }

        logLifecycleEvent(
            event = "REQUEST_CREATED",
            requestId = requestId,
            placementId = slot.placementId,
            format = format,
            status = if (showWhenLoaded) "USER_CLICK" else "BACKGROUND_PRELOAD"
        )

        // STRICT DATABASE-FIRST ORDER:
        // 1) Save unique requestId in Room on IO coroutine without blocking Main thread.
        // 2) Verify persistence succeeded and requestId was not already processed.
        // 3) ONLY THEN invoke UnityAds.load() on Main thread.
        scope.launch {
            val saved = statisticsManager.recordAdRequest(
                requestId = requestId,
                placementId = slot.placementId,
                adFormat = format.name
            )

            if (!saved) {
                val notifyUser = synchronized(lock) {
                    if (slot.requestId == requestId && slot.status == SlotStatus.LOADING) {
                        val wasUserTap = slot.showWhenLoaded
                        slot.resetToIdle()
                        publishUiStateLocked()
                        wasUserTap
                    } else {
                        false
                    }
                }
                logLifecycleEvent(
                    event = "AD_LOAD_FAILED",
                    requestId = requestId,
                    placementId = slot.placementId,
                    format = format,
                    status = "DATABASE_SAVE_FAILED_ABORTED_LOAD"
                )
                if (notifyUser) {
                    emitFeedback(R.string.err_ad_load_failed, isError = true)
                }
                return@launch
            }

            logLifecycleEvent(
                event = "REQUEST_SAVED",
                requestId = requestId,
                placementId = slot.placementId,
                format = format,
                status = "PERSISTED_IN_ROOM"
            )

            val stillValid = synchronized(lock) {
                slot.requestId == requestId && slot.status == SlotStatus.LOADING
            }
            if (!stillValid) return@launch

            val loadListener = object : IUnityAdsLoadListener {
                override fun onUnityAdsAdLoaded(loadedPlacementId: String) {
                    handleAdLoaded(format, requestId)
                }

                override fun onUnityAdsFailedToLoad(
                    failedPlacementId: String,
                    error: UnityAds.UnityAdsLoadError,
                    message: String
                ) {
                    handleAdLoadFailed(format, requestId, error, message)
                }
            }

            mainThreadRunner {
                val canInvokeLoad = synchronized(lock) {
                    slot.requestId == requestId && slot.status == SlotStatus.LOADING
                }
                if (!canInvokeLoad) return@mainThreadRunner

                logLifecycleEvent(
                    event = "UNITY_LOAD_CALLED",
                    requestId = requestId,
                    placementId = slot.placementId,
                    format = format,
                    status = "CALLING_UNITY_ADS_LOAD"
                )
                try {
                    gateway.load(slot.placementId, loadListener)
                } catch (t: Throwable) {
                    handleAdLoadFailed(
                        format = format,
                        requestId = requestId,
                        error = UnityAds.UnityAdsLoadError.INTERNAL_ERROR,
                        message = t.message ?: "Unexpected UnityAds.load exception"
                    )
                }
            }
        }
    }

    private fun handleAdLoaded(format: AdFormat, requestId: String) {
        val slot = slotFor(format)
        var activityToShow: Activity? = null
        var shouldShowNow = false
        var activityUnavailable = false

        synchronized(lock) {
            if (slot.requestId != requestId || slot.status != SlotStatus.LOADING || slot.hasLoaded) {
                return
            }
            slot.hasLoaded = true
            slot.lastFailureTimestampMs = 0L

            if (slot.showWhenLoaded && !isAnySlotShowingLocked() && !slot.hasShown) {
                val targetActivity = slot.pendingActivityRef?.get()
                if (isActivityValid(targetActivity)) {
                    slot.hasShown = true
                    slot.status = SlotStatus.SHOWING
                    slot.showWhenLoaded = false
                    slot.pendingActivityRef = null
                    activityToShow = targetActivity
                    shouldShowNow = true
                } else {
                    // Keep ad ready so user can show it once Activity is active again
                    slot.status = SlotStatus.READY
                    slot.showWhenLoaded = false
                    slot.pendingActivityRef = null
                    activityUnavailable = true
                }
            } else {
                slot.status = SlotStatus.READY
                slot.showWhenLoaded = false
                slot.pendingActivityRef = null
            }
            publishUiStateLocked()
        }

        logLifecycleEvent(
            event = "AD_LOAD_SUCCESS",
            requestId = requestId,
            placementId = slot.placementId,
            format = format,
            status = if (shouldShowNow) "LOADED_AND_SHOWING" else "LOADED_READY"
        )

        scope.launch {
            statisticsManager.markAdLoaded(requestId)
        }

        if (activityUnavailable) {
            emitFeedback(R.string.err_activity_unavailable, isError = true)
            return
        }

        if (shouldShowNow) {
            activityToShow?.let { target ->
                dispatchShowOnMainThread(target, slot, requestId)
            }
        }
    }

    private fun dispatchShowOnMainThread(activity: Activity, slot: PlacementSlot, requestId: String) {
        val showListener = object : IUnityAdsShowListener {
            override fun onUnityAdsShowFailure(
                failedPlacementId: String,
                error: UnityAds.UnityAdsShowError,
                message: String
            ) {
                handleShowFailure(slot.format, requestId, error, message)
            }

            override fun onUnityAdsShowStart(startedPlacementId: String) {
                handleShowStart(slot.format, requestId)
            }

            override fun onUnityAdsShowClick(clickedPlacementId: String) {
                safeLogInfo("Unity Ad clicked (requestId=$requestId, placementId=$clickedPlacementId)")
            }

            override fun onUnityAdsShowComplete(
                completedPlacementId: String,
                state: UnityAds.UnityAdsShowCompletionState
            ) {
                handleShowComplete(slot.format, requestId, state)
            }
        }

        mainThreadRunner {
            if (!isActivityValid(activity)) {
                synchronized(lock) {
                    if (slot.requestId == requestId) {
                        slot.resetToIdle()
                        publishUiStateLocked()
                    }
                }
                scope.launch { statisticsManager.markAdFailed(requestId) }
                emitFeedback(R.string.err_activity_unavailable, isError = true)
                return@mainThreadRunner
            }

            logLifecycleEvent(
                event = "UNITY_SHOW_CALLED",
                requestId = requestId,
                placementId = slot.placementId,
                format = slot.format,
                status = "CALLING_UNITY_ADS_SHOW"
            )
            try {
                gateway.show(activity, slot.placementId, showListener)
            } catch (t: Throwable) {
                handleShowFailure(
                    format = slot.format,
                    requestId = requestId,
                    error = UnityAds.UnityAdsShowError.INTERNAL_ERROR,
                    message = t.message ?: "Unexpected UnityAds.show exception"
                )
            }
        }
    }

    private fun handleAdLoadFailed(
        format: AdFormat,
        requestId: String,
        error: UnityAds.UnityAdsLoadError,
        message: String
    ) {
        val slot = slotFor(format)
        val wasUserRequested: Boolean
        synchronized(lock) {
            if (slot.requestId != requestId || slot.status != SlotStatus.LOADING) {
                return
            }
            wasUserRequested = slot.showWhenLoaded
            if (wasUserRequested) {
                slot.lastFailureTimestampMs = timeMillisProvider()
            }
            slot.resetToIdle()
            publishUiStateLocked()
        }

        logLifecycleEvent(
            event = "AD_LOAD_FAILED",
            requestId = requestId,
            placementId = slot.placementId,
            format = format,
            status = "error=$error, message=$message"
        )

        scope.launch {
            statisticsManager.markAdFailed(requestId)
        }

        // Never trigger an automatic retry loop on load failure!
        if (wasUserRequested) {
            val messageRes = when (error) {
                UnityAds.UnityAdsLoadError.NO_FILL -> R.string.err_ad_not_available
                UnityAds.UnityAdsLoadError.TIMEOUT -> R.string.err_ad_timeout
                UnityAds.UnityAdsLoadError.INVALID_ARGUMENT -> R.string.err_ad_invalid_config
                UnityAds.UnityAdsLoadError.INITIALIZE_FAILED -> R.string.err_ad_init_failed
                UnityAds.UnityAdsLoadError.INTERNAL_ERROR -> R.string.err_ad_load_failed
            }
            emitFeedback(messageRes, isError = true)
        }
    }

    private fun handleShowStart(format: AdFormat, requestId: String) {
        val slot = slotFor(format)
        val shouldRecordImpression = synchronized(lock) {
            if (slot.requestId != requestId || slot.hasStartedImpression) {
                false
            } else {
                slot.hasStartedImpression = true
                true
            }
        }
        if (!shouldRecordImpression) return

        logLifecycleEvent(
            event = "AD_SHOW_STARTED",
            requestId = requestId,
            placementId = slot.placementId,
            format = format,
            status = "IMPRESSION_STARTED"
        )

        // Count an impression ONLY after actual Unity Ads start callback (max 1 per request)
        scope.launch {
            statisticsManager.recordAdImpression(requestId)
        }
    }

    private fun handleShowComplete(
        format: AdFormat,
        requestId: String,
        state: UnityAds.UnityAdsShowCompletionState
    ) {
        val slot = slotFor(format)
        val shouldGrantReward: Boolean
        val processed = synchronized(lock) {
            if (slot.requestId != requestId || slot.hasCompleted) {
                shouldGrantReward = false
                false
            } else {
                slot.hasCompleted = true
                shouldGrantReward =
                    format == AdFormat.REWARDED &&
                        state == UnityAds.UnityAdsShowCompletionState.COMPLETED &&
                        !slot.rewardGranted
                if (shouldGrantReward) {
                    slot.rewardGranted = true
                }
                slot.resetToIdle()
                publishUiStateLocked()
                true
            }
        }
        if (!processed) return

        logLifecycleEvent(
            event = "AD_SHOW_COMPLETED",
            requestId = requestId,
            placementId = slot.placementId,
            format = format,
            status = state.name
        )

        when {
            shouldGrantReward -> {
                val transactionId = "reward_$requestId"
                scope.launch {
                    val granted = statisticsManager.grantRewardOnce(
                        transactionId = transactionId,
                        requestId = requestId,
                        placementId = slot.placementId
                    )
                    if (granted) {
                        logLifecycleEvent(
                            event = "REWARD_GRANTED",
                            requestId = requestId,
                            placementId = slot.placementId,
                            format = format,
                            status = "transactionId=$transactionId"
                        )
                        emitFeedback(
                            messageResId = R.string.msg_reward_collected,
                            isError = false,
                            isRewardSuccess = true
                        )
                    }
                }
            }

            format == AdFormat.REWARDED -> {
                scope.launch { statisticsManager.markAdSkipped(requestId) }
                emitFeedback(R.string.msg_ad_skipped, isError = false)
            }

            else -> {
                // Interstitial ads must NEVER grant rewards
                scope.launch { statisticsManager.markAdCompletedWithoutReward(requestId) }
                emitFeedback(R.string.msg_interstitial_completed, isError = false)
            }
        }

        // Automatically preload the next ad for this placement in the background
        if (enableAutoPreload && isInternetAvailableProvider()) {
            loadPlacement(format = format, showWhenLoaded = false, activity = null)
        }
    }

    private fun handleShowFailure(
        format: AdFormat,
        requestId: String,
        error: UnityAds.UnityAdsShowError,
        message: String
    ) {
        val slot = slotFor(format)
        val processed = synchronized(lock) {
            if (slot.requestId != requestId || slot.status != SlotStatus.SHOWING) {
                false
            } else {
                slot.resetToIdle()
                publishUiStateLocked()
                true
            }
        }
        if (!processed) return

        logLifecycleEvent(
            event = "AD_SHOW_FAILED",
            requestId = requestId,
            placementId = slot.placementId,
            format = format,
            status = "error=$error, message=$message"
        )

        scope.launch {
            statisticsManager.markAdFailed(requestId)
        }

        val messageRes = when (error) {
            UnityAds.UnityAdsShowError.NO_CONNECTION -> R.string.err_internet_required
            UnityAds.UnityAdsShowError.ALREADY_SHOWING -> R.string.err_ad_already_showing
            UnityAds.UnityAdsShowError.NOT_INITIALIZED -> R.string.err_ad_init_failed
            UnityAds.UnityAdsShowError.INVALID_ARGUMENT -> R.string.err_ad_invalid_config
            UnityAds.UnityAdsShowError.NOT_READY,
            UnityAds.UnityAdsShowError.EXPIRED -> R.string.err_ad_not_available
            UnityAds.UnityAdsShowError.TIMEOUT -> R.string.err_ad_timeout
            UnityAds.UnityAdsShowError.VIDEO_PLAYER_ERROR,
            UnityAds.UnityAdsShowError.INTERNAL_ERROR -> R.string.err_ad_show_failed
            else -> R.string.err_ad_show_failed
        }
        emitFeedback(messageRes, isError = true)

        // Automatically reload a fresh ad for this placement after show failure (if online & initialized)
        if (enableAutoPreload &&
            isInternetAvailableProvider() &&
            error != UnityAds.UnityAdsShowError.NO_CONNECTION &&
            error != UnityAds.UnityAdsShowError.NOT_INITIALIZED
        ) {
            loadPlacement(format = format, showWhenLoaded = false, activity = null)
        }
    }

    private fun PlacementSlot.resetToIdle() {
        status = SlotStatus.IDLE
        requestId = null
        hasLoaded = false
        hasShown = false
        hasStartedImpression = false
        hasCompleted = false
        rewardGranted = false
        showWhenLoaded = false
        pendingActivityRef = null
    }

    private fun emitFeedback(
        @StringRes messageResId: Int,
        isError: Boolean,
        isRewardSuccess: Boolean = false
    ) {
        _feedbackEvents.tryEmit(
            AdFeedbackEvent(
                messageResId = messageResId,
                isError = isError,
                isRewardSuccess = isRewardSuccess
            )
        )
    }

    private fun logLifecycleEvent(
        event: String,
        requestId: String,
        placementId: String,
        format: AdFormat,
        status: String
    ) {
        val timestamp = timeMillisProvider()
        val line =
            "[$event] requestId=$requestId | adUnitId=$placementId | format=${format.name} | timestamp=$timestamp | status=$status"
        if (event.contains("FAILED")) {
            safeLogError(line)
        } else {
            safeLogInfo(line)
        }
    }

    private fun safeLogInfo(message: String) {
        try {
            Log.i(TAG, message)
        } catch (_: Throwable) {
        }
    }

    private fun safeLogError(message: String) {
        try {
            Log.e(TAG, message)
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val TAG = "UnityAdsDiagnostics"
        const val DEFAULT_FAILURE_COOLDOWN_MS = 30_000L
    }
}
