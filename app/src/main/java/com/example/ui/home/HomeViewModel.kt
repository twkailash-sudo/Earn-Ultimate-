package com.example.ui.home

import android.app.Activity
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ads.AdFeedbackEvent
import com.example.ads.AdManagerUiState
import com.example.ads.UnityAdsManager
import com.example.data.local.ThemePreferences
import com.example.network.NetworkStatus
import com.example.network.NetworkStatusMonitor
import com.example.stats.StatisticsManager
import com.example.stats.UserStatistics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ActiveDialog {
    NONE,
    RATE,
    PRIVACY,
    CONTACT
}

data class HomeUiState(
    val isDarkMode: Boolean = true,
    val adConsentGranted: Boolean = true,
    val networkStatus: NetworkStatus = NetworkStatus(),
    val statistics: UserStatistics = UserStatistics(),
    val adState: AdManagerUiState = AdManagerUiState(),
    val activeDialog: ActiveDialog = ActiveDialog.NONE,
    val latestFeedback: AdFeedbackEvent? = null
)

class HomeViewModel(
    private val statisticsManager: StatisticsManager,
    private val themePreferences: ThemePreferences,
    private val networkStatusMonitor: NetworkStatusMonitor,
    private val unityAdsManager: UnityAdsManager
) : ViewModel() {

    private val _activeDialog = MutableStateFlow(ActiveDialog.NONE)
    private val _latestFeedback = MutableStateFlow<AdFeedbackEvent?>(null)

    private val baseFlow = combine(
        themePreferences.isDarkModeFlow,
        themePreferences.adConsentGrantedFlow,
        networkStatusMonitor.status,
        statisticsManager.statisticsFlow,
        unityAdsManager.uiState
    ) { isDark, consent, network, stats, adState ->
        HomeUiState(
            isDarkMode = isDark,
            adConsentGranted = consent,
            networkStatus = network,
            statistics = stats,
            adState = adState
        )
    }

    val uiState: StateFlow<HomeUiState> = combine(
        baseFlow,
        _activeDialog,
        _latestFeedback
    ) { base, dialog, feedback ->
        base.copy(
            activeDialog = dialog,
            latestFeedback = feedback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(
            networkStatus = networkStatusMonitor.status.value,
            adState = unityAdsManager.uiState.value
        )
    )

    init {
        viewModelScope.launch {
            statisticsManager.syncCalendarDate()
        }
        viewModelScope.launch {
            unityAdsManager.feedbackEvents.collect { event ->
                _latestFeedback.value = event
            }
        }
    }

    fun onResume() {
        networkStatusMonitor.refreshStatus()
        viewModelScope.launch {
            statisticsManager.syncCalendarDate()
        }
    }

    fun toggleTheme() {
        val nextDarkMode = !uiState.value.isDarkMode
        viewModelScope.launch {
            themePreferences.setDarkMode(nextDarkMode)
        }
    }

    fun onShowRewardedAdClicked(activity: Activity?) {
        _latestFeedback.value = null
        unityAdsManager.requestAndShowRewardedAd(activity)
    }

    fun onShowInterstitialAdClicked(activity: Activity?) {
        _latestFeedback.value = null
        unityAdsManager.requestAndShowInterstitialAd(activity)
    }

    fun dismissFeedback() {
        _latestFeedback.value = null
    }

    fun showFeedbackMessage(@StringRes messageResId: Int, isError: Boolean = false) {
        _latestFeedback.value = AdFeedbackEvent(messageResId = messageResId, isError = isError)
    }

    fun openDialog(dialog: ActiveDialog) {
        _activeDialog.value = dialog
    }

    fun dismissDialog() {
        _activeDialog.value = ActiveDialog.NONE
    }

    fun updateAdConsent(consentGranted: Boolean, @StringRes confirmationResId: Int) {
        viewModelScope.launch {
            themePreferences.setAdConsentGranted(consentGranted)
            unityAdsManager.applyPrivacyConsent(consentGranted)
            _activeDialog.value = ActiveDialog.NONE
            _latestFeedback.value = AdFeedbackEvent(
                messageResId = confirmationResId,
                isError = false,
                isRewardSuccess = true
            )
        }
    }

    class Factory(
        private val statisticsManager: StatisticsManager,
        private val themePreferences: ThemePreferences,
        private val networkStatusMonitor: NetworkStatusMonitor,
        private val unityAdsManager: UnityAdsManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(
                statisticsManager = statisticsManager,
                themePreferences = themePreferences,
                networkStatusMonitor = networkStatusMonitor,
                unityAdsManager = unityAdsManager
            ) as T
        }
    }
}
