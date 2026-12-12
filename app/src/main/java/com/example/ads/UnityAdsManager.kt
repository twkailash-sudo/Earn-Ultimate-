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
import com.unity3d.ads.UnityAdsLoadOptions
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
    val testMode: Boolean = UnityAdsConfig.TEST_MODE
) {
    val isBusy: Boolean get() = phase != AdSessionPhase.IDLE
}

data class AdFeedbackEvent(
    @StringRes val messageResId: Int,
    val isError: Boolean,
    val isRewardSuccess: Boolean = false
)

/**
 * Abstraction over direct Unity Ads SDK static calls so production uses the real Unity Ads SDK
 * directly while JVM unit tests can verify the strict one-request-one-impression state machine.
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
        requestId: String,
        listener: IUnityAdsLoadListener
    )

    fun show(
        activity: Activity,
        placementId: String,
        requestId: String,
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
            Log.w(TAG, "Unable to commit Unity Ads privacy metadata: ${t.message}")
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
            java.io.File(appCtx.cacheDir, "WebView/Default/HTTP Cache/Code Cache/wasm").mkdirs()
        } catch (_: Throwable) {
            // Best-effort cache directory preparation
        }
        try {
            androidx.startup.AppInitializer.getInstance(appCtx)
                .initializeComponent(com.unity3d.services.core.configuration.AdsSdkInitializer::class.java)
        } catch (t: Throwable) {
            Log.w(TAG, "AdsSdkInitializer manual init note: ${t.message}")
        }
        UnityAds.initialize(appCtx, gameId, testMode, listener)
    }

    override fun load(
        placementId: String,
        requestId: String,
        listener: IUnityAdsLoadListener
    ) {
        val options = UnityAdsLoadOptions().apply {
            setObjectId(requestId)
        }
        UnityAds.load(placementId, options, listener)
    }

    override fun show(
        activity: Activity,
        placementId: String,
        requestId: String,
        listener: IUnityAdsShowListener
    ) {
        val options = UnityAdsShowOptions().apply {
            setObjectId(requestId)
        }
        UnityAds.show(activity, placementId, options, listener)
    }

    companion object {
        private const val TAG = "RealUnityAdsGateway"
    }
}

/**
 * Enforces strict Direct Unity Ads lifecycle rules:
 * - Defers Unity Ads WebView/SDK initialization until an ad is requested, keeping startup fast and
 *   avoiding unnecessary background WebView initialization on cold launch.
 * - One button click -> One unique requestId -> Exactly one load call.
 * - Duplicate requests are blocked while any request is initializing, loading, or showing.
 * - Loaded ad is shown at most once; never auto-retried on failure.
 * - Impressions are counted ONLY on UnityAds onUnityAdsShowStart (max 1 per request).
 * - Rewards are granted ONLY on Rewarded ad COMPLETED state (deduplicated permanently in Room).
 * - Interstitial ads NEVER grant rewards.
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
    private val requestIdGenerator: () -> String = { UUID.randomUUID().toString() }
) {

    private data class ActiveAdSession(
        val requestId: String,
        val placementId: String,
        val format: AdFormat,
        var activityRef: WeakReference<Activity>,
        var hasLoaded: Boolean = false,
        var hasShown: Boolean = false,
        var hasStartedImpression: Boolean = false,
        var hasCompleted: Boolean = false,
        var rewardGranted: Boolean = false
    )

    private val lock = Any()
    private var activeSession: ActiveAdSession? = null

    @Volatile
    private var pendingConsentGranted: Boolean = true

    private val _uiState = MutableStateFlow(AdManagerUiState(testMode = testMode))
    val uiState: StateFlow<AdManagerUiState> = _uiState.asStateFlow()

    private val _feedbackEvents = MutableSharedFlow<AdFeedbackEvent>(extraBufferCapacity = 8)
    val feedbackEvents: SharedFlow<AdFeedbackEvent> = _feedbackEvents.asSharedFlow()

    fun setPendingPrivacyConsent(consentGranted: Boolean) {
        pendingConsentGranted = consentGranted
    }

    fun applyPrivacyConsent(consentGranted: Boolean) {
        pendingConsentGranted = consentGranted
        val initialized = synchronized(lock) {
            _uiState.value.sdkInitState == SdkInitState.INITIALIZED || gateway.isInitialized()
        }
        if (initialized) {
            mainThreadRunner {
                gateway.applyPrivacyConsent(appContext, consentGranted)
            }
        }
    }

    fun initializeSdk(onComplete: (() -> Unit)? = null, onFailed: (() -> Unit)? = null) {
        synchronized(lock) {
            if (_uiState.value.sdkInitState == SdkInitState.INITIALIZING) {
                return
            }
            if (gateway.isInitialized() || _uiState.value.sdkInitState == SdkInitState.INITIALIZED) {
                _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.INITIALIZED)
                onComplete?.invoke()
                return
            }
            if (gameId.isBlank()) {
                _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.FAILED)
                emitFeedback(R.string.err_ad_invalid_config, isError = true)
                onFailed?.invoke()
                return
            }
            _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.INITIALIZING)
        }

        mainThreadRunner {
            try {
                gateway.applyPrivacyConsent(appContext, pendingConsentGranted)
                gateway.initialize(
                    context = appContext.applicationContext,
                    gameId = gameId,
                    testMode = testMode,
                    listener = object : IUnityAdsInitializationListener {
                        override fun onInitializationComplete() {
                            synchronized(lock) {
                                _uiState.value =
                                    _uiState.value.copy(sdkInitState = SdkInitState.INITIALIZED)
                            }
                            Log.i(
                                TAG,
                                "Unity Ads SDK initialized successfully (gameId=$gameId, testMode=$testMode)"
                            )
                            onComplete?.invoke()
                        }

                        override fun onInitializationFailed(
                            error: UnityAds.UnityAdsInitializationError,
                            message: String
                        ) {
                            synchronized(lock) {
                                _uiState.value =
                                    _uiState.value.copy(sdkInitState = SdkInitState.FAILED)
                            }
                            Log.e(TAG, "Unity Ads initialization failed: $error - $message")
                            onFailed?.invoke()
                        }
                    }
                )
            } catch (t: Throwable) {
                synchronized(lock) {
                    _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.FAILED)
                }
                Log.e(TAG, "Unity Ads initialize threw exception: ${t.message}", t)
                onFailed?.invoke()
            }
        }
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

        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            emitFeedback(R.string.err_activity_unavailable, isError = true)
            return
        }

        val placementId = when (format) {
            AdFormat.REWARDED -> rewardedAdUnitId
            AdFormat.INTERSTITIAL -> interstitialAdUnitId
        }

        if (gameId.isBlank() || placementId.isBlank()) {
            emitFeedback(R.string.err_ad_invalid_config, isError = true)
            return
        }

        var needsInitialization = false
        val session: ActiveAdSession = synchronized(lock) {
            val currentSession = activeSession
            if (currentSession != null) {
                val msg = if (_uiState.value.phase == AdSessionPhase.SHOWING) {
                    R.string.err_ad_already_showing
                } else {
                    R.string.err_ad_in_progress
                }
                emitFeedback(msg, isError = true)
                return
            }

            if (gateway.isInitialized() && _uiState.value.sdkInitState != SdkInitState.INITIALIZED) {
                _uiState.value = _uiState.value.copy(sdkInitState = SdkInitState.INITIALIZED)
            }

            when (_uiState.value.sdkInitState) {
                SdkInitState.INITIALIZING -> {
                    emitFeedback(R.string.err_ad_initializing, isError = true)
                    return
                }

                SdkInitState.NOT_INITIALIZED, SdkInitState.FAILED -> {
                    needsInitialization = true
                }

                SdkInitState.INITIALIZED -> {
                    needsInitialization = false
                }
            }

            val requestId = requestIdGenerator()
            val newSession = ActiveAdSession(
                requestId = requestId,
                placementId = placementId,
                format = format,
                activityRef = WeakReference(activity)
            )
            activeSession = newSession
            _uiState.value = _uiState.value.copy(
                phase = AdSessionPhase.LOADING,
                activeFormat = format,
                activeRequestId = requestId
            )
            newSession
        }

        if (needsInitialization) {
            initializeSdk(
                onComplete = {
                    val stillActive = synchronized(lock) {
                        activeSession?.requestId == session.requestId
                    }
                    if (stillActive) {
                        executeSingleLoad(session)
                    }
                },
                onFailed = {
                    if (clearSession(session.requestId)) {
                        emitFeedback(R.string.err_ad_init_failed, isError = true)
                    }
                }
            )
        } else {
            executeSingleLoad(session)
        }
    }

    private fun executeSingleLoad(session: ActiveAdSession) {
        // Persist the actual load request (never counts as an impression or reward)
        scope.launch {
            statisticsManager.recordAdRequest(
                requestId = session.requestId,
                placementId = session.placementId,
                adFormat = session.format.name
            )
        }

        val loadListener = object : IUnityAdsLoadListener {
            override fun onUnityAdsAdLoaded(loadedPlacementId: String) {
                handleAdLoaded(session.requestId, loadedPlacementId)
            }

            override fun onUnityAdsFailedToLoad(
                failedPlacementId: String,
                error: UnityAds.UnityAdsLoadError,
                message: String
            ) {
                handleAdLoadFailed(session.requestId, error, message)
            }
        }

        mainThreadRunner {
            try {
                gateway.load(session.placementId, session.requestId, loadListener)
            } catch (t: Throwable) {
                Log.e(TAG, "UnityAds.load exception: ${t.message}", t)
                handleAdLoadFailed(
                    session.requestId,
                    UnityAds.UnityAdsLoadError.INTERNAL_ERROR,
                    t.message ?: "Unexpected load error"
                )
            }
        }
    }

    private fun handleAdLoaded(requestId: String, placementId: String) {
        val targetActivity: Activity?
        val sessionFormat: AdFormat
        val sessionPlacement: String

        synchronized(lock) {
            val session = activeSession
            if (session == null || session.requestId != requestId) {
                return
            }
            // Guarantee loaded ad can NEVER be shown more than once
            if (session.hasShown) {
                return
            }
            session.hasLoaded = true
            session.hasShown = true
            sessionFormat = session.format
            sessionPlacement = session.placementId
            targetActivity = session.activityRef.get()
            _uiState.value = _uiState.value.copy(phase = AdSessionPhase.SHOWING)
        }

        scope.launch {
            statisticsManager.markAdLoaded(requestId)
        }

        if (targetActivity == null || targetActivity.isFinishing || targetActivity.isDestroyed) {
            clearSession(requestId)
            scope.launch { statisticsManager.markAdFailed(requestId) }
            emitFeedback(R.string.err_activity_unavailable, isError = true)
            return
        }

        val showListener = object : IUnityAdsShowListener {
            override fun onUnityAdsShowFailure(
                failedPlacementId: String,
                error: UnityAds.UnityAdsShowError,
                message: String
            ) {
                handleShowFailure(requestId, error, message)
            }

            override fun onUnityAdsShowStart(startedPlacementId: String) {
                handleShowStart(requestId)
            }

            override fun onUnityAdsShowClick(clickedPlacementId: String) {
                Log.d(TAG, "Unity Ad clicked: $clickedPlacementId (requestId=$requestId)")
            }

            override fun onUnityAdsShowComplete(
                completedPlacementId: String,
                state: UnityAds.UnityAdsShowCompletionState
            ) {
                handleShowComplete(requestId, sessionFormat, sessionPlacement, state)
            }
        }

        mainThreadRunner {
            if (targetActivity.isFinishing || targetActivity.isDestroyed) {
                clearSession(requestId)
                scope.launch { statisticsManager.markAdFailed(requestId) }
                emitFeedback(R.string.err_activity_unavailable, isError = true)
                return@mainThreadRunner
            }
            try {
                gateway.show(targetActivity, placementId, requestId, showListener)
            } catch (t: Throwable) {
                Log.e(TAG, "UnityAds.show exception: ${t.message}", t)
                handleShowFailure(
                    requestId,
                    UnityAds.UnityAdsShowError.INTERNAL_ERROR,
                    t.message ?: "Unexpected show error"
                )
            }
        }
    }

    private fun handleAdLoadFailed(
        requestId: String,
        error: UnityAds.UnityAdsLoadError,
        message: String
    ) {
        if (!clearSession(requestId)) return
        Log.w(TAG, "Unity Ads failed to load (requestId=$requestId, error=$error, msg=$message)")

        scope.launch {
            statisticsManager.markAdFailed(requestId)
        }

        val messageRes = when (error) {
            UnityAds.UnityAdsLoadError.NO_FILL -> R.string.err_ad_not_available
            UnityAds.UnityAdsLoadError.TIMEOUT -> R.string.err_ad_timeout
            UnityAds.UnityAdsLoadError.INVALID_ARGUMENT -> R.string.err_ad_invalid_config
            UnityAds.UnityAdsLoadError.INITIALIZE_FAILED -> R.string.err_ad_init_failed
            UnityAds.UnityAdsLoadError.INTERNAL_ERROR -> R.string.err_ad_load_failed
        }
        // Never auto-retry; user may manually tap again.
        emitFeedback(messageRes, isError = true)
    }

    private fun handleShowStart(requestId: String) {
        val shouldRecordImpression = synchronized(lock) {
            val session = activeSession
            if (session == null || session.requestId != requestId || session.hasStartedImpression) {
                false
            } else {
                session.hasStartedImpression = true
                true
            }
        }
        if (!shouldRecordImpression) return

        // Count an impression ONLY after actual Unity Ads start callback (max 1 per request)
        scope.launch {
            statisticsManager.recordAdImpression(requestId)
        }
    }

    private fun handleShowComplete(
        requestId: String,
        format: AdFormat,
        placementId: String,
        state: UnityAds.UnityAdsShowCompletionState
    ) {
        val shouldProcessCompletion = synchronized(lock) {
            val session = activeSession
            if (session == null || session.requestId != requestId || session.hasCompleted) {
                false
            } else {
                session.hasCompleted = true
                if (format == AdFormat.REWARDED && state == UnityAds.UnityAdsShowCompletionState.COMPLETED) {
                    session.rewardGranted = true
                }
                activeSession = null
                _uiState.value = _uiState.value.copy(
                    phase = AdSessionPhase.IDLE,
                    activeFormat = null,
                    activeRequestId = null
                )
                true
            }
        }
        if (!shouldProcessCompletion) return

        when {
            format == AdFormat.REWARDED && state == UnityAds.UnityAdsShowCompletionState.COMPLETED -> {
                val transactionId = "reward_$requestId"
                scope.launch {
                    val granted = statisticsManager.grantRewardOnce(
                        transactionId = transactionId,
                        requestId = requestId,
                        placementId = placementId
                    )
                    if (granted) {
                        emitFeedback(
                            messageResId = R.string.msg_reward_collected,
                            isError = false,
                            isRewardSuccess = true
                        )
                    }
                }
            }

            format == AdFormat.REWARDED -> {
                // Skipped rewarded ad -> NO reward
                scope.launch { statisticsManager.markAdSkipped(requestId) }
                emitFeedback(R.string.msg_ad_skipped, isError = false)
            }

            else -> {
                // Interstitial ad -> NEVER grants rewards
                scope.launch { statisticsManager.markAdCompletedWithoutReward(requestId) }
                emitFeedback(R.string.msg_interstitial_completed, isError = false)
            }
        }
    }

    private fun handleShowFailure(
        requestId: String,
        error: UnityAds.UnityAdsShowError,
        message: String
    ) {
        if (!clearSession(requestId)) return
        Log.w(TAG, "Unity Ads failed to show (requestId=$requestId, error=$error, msg=$message)")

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
    }

    private fun clearSession(requestId: String): Boolean {
        return synchronized(lock) {
            val session = activeSession
            if (session == null || session.requestId != requestId) {
                false
            } else {
                activeSession = null
                _uiState.value = _uiState.value.copy(
                    phase = AdSessionPhase.IDLE,
                    activeFormat = null,
                    activeRequestId = null
                )
                true
            }
        }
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

    companion object {
        private const val TAG = "UnityAdsManager"
    }
}
