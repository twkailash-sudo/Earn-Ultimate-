package com.example

import android.app.Application
import com.example.ads.UnityAdsManager
import com.example.data.local.EarnUltimateDatabase
import com.example.data.local.ThemePreferences
import com.example.network.NetworkStatusMonitor
import com.example.stats.StatisticsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class EarnUltimateApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: EarnUltimateDatabase
        private set

    lateinit var themePreferences: ThemePreferences
        private set

    lateinit var statisticsManager: StatisticsManager
        private set

    lateinit var networkStatusMonitor: NetworkStatusMonitor
        private set

    lateinit var unityAdsManager: UnityAdsManager
        private set

    override fun onCreate() {
        super.onCreate()
        database = EarnUltimateDatabase.getInstance(this)
        themePreferences = ThemePreferences(this)
        statisticsManager = StatisticsManager(database.statsDao())
        networkStatusMonitor = NetworkStatusMonitor(this)
        networkStatusMonitor.start()

        unityAdsManager = UnityAdsManager(
            appContext = this,
            statisticsManager = statisticsManager,
            isInternetAvailableProvider = { networkStatusMonitor.status.value.isInternetConnected },
            scope = appScope
        )

        // Sync calendar date and load saved privacy consent without triggering eager WebView startup
        appScope.launch {
            statisticsManager.syncCalendarDate()
            val consentGranted = themePreferences.adConsentGrantedFlow.first()
            unityAdsManager.setPendingPrivacyConsent(consentGranted)
        }
    }
}
