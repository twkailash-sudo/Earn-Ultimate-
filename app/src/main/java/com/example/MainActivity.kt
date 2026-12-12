package com.example

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ads.UnityAdsConfig
import com.example.ui.home.ActiveDialog
import com.example.ui.home.ContactSupportDialog
import com.example.ui.home.EarnUltimateHomeScreen
import com.example.ui.home.HomeViewModel
import com.example.ui.home.PrivacyConsentDialog
import com.example.ui.home.RateAppDialog
import com.example.ui.theme.EarnUltimateTheme

class MainActivity : ComponentActivity() {

    private val viewModel: HomeViewModel by viewModels {
        val app = application as EarnUltimateApp
        HomeViewModel.Factory(
            statisticsManager = app.statisticsManager,
            themePreferences = app.themePreferences,
            networkStatusMonitor = app.networkStatusMonitor,
            unityAdsManager = app.unityAdsManager
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(uiState.isDarkMode) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                    navigationBarStyle = if (uiState.isDarkMode) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
            }

            EarnUltimateTheme(darkTheme = uiState.isDarkMode) {
                EarnUltimateHomeScreen(
                    uiState = uiState,
                    onToggleTheme = viewModel::toggleTheme,
                    onShowRewardedAd = { viewModel.onShowRewardedAdClicked(this@MainActivity) },
                    onShowInterstitialAd = { viewModel.onShowInterstitialAdClicked(this@MainActivity) },
                    onDismissFeedback = viewModel::dismissFeedback,
                    onOpenTelegram = ::openTelegramCommunity,
                    onShareApp = ::shareApplication,
                    onOpenRateDialog = { viewModel.openDialog(ActiveDialog.RATE) },
                    onOpenPrivacyDialog = { viewModel.openDialog(ActiveDialog.PRIVACY) },
                    onOpenContactDialog = { viewModel.openDialog(ActiveDialog.CONTACT) }
                )

                when (uiState.activeDialog) {
                    ActiveDialog.PRIVACY -> PrivacyConsentDialog(
                        initialConsentGranted = uiState.adConsentGranted,
                        onSaveConsent = { granted ->
                            viewModel.updateAdConsent(granted, R.string.msg_consent_saved)
                        },
                        onDismiss = viewModel::dismissDialog
                    )

                    ActiveDialog.CONTACT -> ContactSupportDialog(
                        onOpenTelegram = ::openTelegramCommunity,
                        onDismiss = viewModel::dismissDialog
                    )

                    ActiveDialog.RATE -> RateAppDialog(
                        onRateNow = ::openPlayStoreRating,
                        onDismiss = viewModel::dismissDialog
                    )

                    ActiveDialog.NONE -> Unit
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
    }

    private fun openTelegramCommunity() {
        val telegramUri = Uri.parse(UnityAdsConfig.TELEGRAM_URL)
        val intent = Intent(Intent.ACTION_VIEW, telegramUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            viewModel.showFeedbackMessage(R.string.msg_no_app_found, isError = true)
        }
    }

    private fun shareApplication() {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.app_name))
            putExtra(Intent.EXTRA_TEXT, getString(R.string.share_app_message))
        }
        val chooser = Intent.createChooser(sendIntent, getString(R.string.share_chooser_title))
        try {
            startActivity(chooser)
        } catch (_: ActivityNotFoundException) {
            viewModel.showFeedbackMessage(R.string.msg_no_app_found, isError = true)
        }
    }

    private fun openPlayStoreRating() {
        val packageId = packageName
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageId"))
        val webIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=$packageId")
        )
        try {
            startActivity(marketIntent)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(webIntent)
            } catch (_: ActivityNotFoundException) {
                viewModel.showFeedbackMessage(R.string.msg_no_app_found, isError = true)
            }
        }
    }
}
