package com.example.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ads.AdFeedbackEvent
import com.example.ads.AdFormat
import com.example.ads.AdManagerUiState
import com.example.ads.AdSessionPhase
import com.example.ads.UnityAdsConfig
import com.example.network.NetworkStatus
import com.example.stats.UserStatistics
import com.example.ui.theme.EarnUltimateTheme

@Composable
fun EarnUltimateHomeScreen(
    uiState: HomeUiState,
    onToggleTheme: () -> Unit,
    onShowRewardedAd: () -> Unit,
    onShowInterstitialAd: () -> Unit,
    onDismissFeedback: () -> Unit,
    onOpenTelegram: () -> Unit,
    onShareApp: () -> Unit,
    onOpenRateDialog: () -> Unit,
    onOpenPrivacyDialog: () -> Unit,
    onOpenContactDialog: () -> Unit
) {
    val colors = EarnUltimateTheme.colors
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scrollState)
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. Full-bleed rounded gradient header matching screenshots
        EarnUltimateGradientHeader(
            isDarkMode = uiState.isDarkMode,
            dayStreak = uiState.statistics.dayStreak,
            onToggleTheme = onToggleTheme
        )

        // Responsive centered body container
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 2. Internet & VPN horizontal status pills
            ConnectivityStatusRow(networkStatus = uiState.networkStatus)

            // 3. Live mode - real ads card
            LiveModeAdsCard(
                adState = uiState.adState,
                latestFeedback = uiState.latestFeedback,
                onShowRewardedAd = onShowRewardedAd,
                onShowInterstitialAd = onShowInterstitialAd,
                onDismissFeedback = onDismissFeedback
            )

            // 4. Your stats card
            YourStatsCard(statistics = uiState.statistics)

            // 5. Community card
            CommunityCard(
                onOpenTelegram = onOpenTelegram,
                onShareApp = onShareApp
            )

            // 6. Bottom links & footer branding
            BottomFooterSection(
                onRateApp = onOpenRateDialog,
                onPrivacy = onOpenPrivacyDialog,
                onContact = onOpenContactDialog,
                onOpenTelegram = onOpenTelegram
            )
        }
    }
}

@Composable
private fun EarnUltimateGradientHeader(
    isDarkMode: Boolean,
    dayStreak: Int,
    onToggleTheme: () -> Unit
) {
    val colors = EarnUltimateTheme.colors
    val headerShape = RoundedCornerShape(bottomStart = 34.dp, bottomEnd = 34.dp)
    val themeToggleCd = stringResource(R.string.cd_toggle_theme)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(headerShape)
            .background(
                brush = Brush.linearGradient(
                    colors = colors.headerGradient,
                    start = Offset(0f, 0f),
                    end = Offset(950f, 1100f)
                )
            )
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 24.dp)
    ) {
        // Top-right LIGHT MODE / DARK MODE toggle
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onToggleTheme)
                .semantics { contentDescription = themeToggleCd }
                .testTag("theme_toggle_button")
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(if (isDarkMode) R.string.mode_light else R.string.mode_dark),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = Color.White
            )
        }

        // Center Hero Branding Column
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 42.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Rounded square dark premium EARN ULTIMATE logo
            val logoShape = RoundedCornerShape(28.dp)
            Box(
                modifier = Modifier
                    .size(134.dp)
                    .shadow(elevation = 10.dp, shape = logoShape)
                    .clip(logoShape)
                    .border(
                        width = 1.5.dp,
                        color = Color.White.copy(alpha = 0.35f),
                        shape = logoShape
                    )
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_earn_ultimate_logo_1797050406575),
                    contentDescription = stringResource(R.string.cd_app_logo),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("header_app_title")
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = stringResource(R.string.app_tagline),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.90f),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Frosted Day Streak Pill
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.White.copy(alpha = 0.22f),
                modifier = Modifier.testTag("day_streak_badge")
            ) {
                Text(
                    text = stringResource(R.string.day_streak_format, dayStreak),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun ConnectivityStatusRow(networkStatus: NetworkStatus) {
    val colors = EarnUltimateTheme.colors

    val internetBg = if (networkStatus.isInternetConnected) {
        colors.internetConnectedBg
    } else {
        colors.internetDisconnectedBg
    }
    val internetText = if (networkStatus.isInternetConnected) {
        colors.internetConnectedText
    } else {
        colors.internetDisconnectedText
    }

    val vpnBg = if (networkStatus.isVpnConnected) {
        colors.vpnConnectedBg
    } else {
        colors.vpnNotConnectedBg
    }
    val vpnText = if (networkStatus.isVpnConnected) {
        colors.vpnConnectedText
    } else {
        colors.vpnNotConnectedText
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        StatusPillCard(
            text = stringResource(
                if (networkStatus.isInternetConnected) {
                    R.string.internet_connected
                } else {
                    R.string.internet_disconnected
                }
            ),
            backgroundColor = internetBg,
            textColor = internetText,
            modifier = Modifier
                .weight(1f)
                .testTag("internet_status_card")
        )
        StatusPillCard(
            text = stringResource(
                if (networkStatus.isVpnConnected) {
                    R.string.vpn_connected
                } else {
                    R.string.vpn_not_connected
                }
            ),
            backgroundColor = vpnBg,
            textColor = vpnText,
            modifier = Modifier
                .weight(1f)
                .testTag("vpn_status_card")
        )
    }
}

@Composable
private fun StatusPillCard(
    text: String,
    backgroundColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.heightIn(min = 42.dp),
        shape = RoundedCornerShape(50),
        color = backgroundColor
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun EarnUltimateSectionCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val colors = EarnUltimateTheme.colors
    val cardShape = RoundedCornerShape(24.dp)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = cardShape,
        color = colors.cardSurface,
        shadowElevation = if (colors.isDark) 0.dp else 6.dp,
        border = BorderStroke(
            width = 1.dp,
            color = colors.cardBorder
        )
    ) {
        content()
    }
}

@Composable
private fun LiveModeAdsCard(
    adState: AdManagerUiState,
    latestFeedback: AdFeedbackEvent?,
    onShowRewardedAd: () -> Unit,
    onShowInterstitialAd: () -> Unit,
    onDismissFeedback: () -> Unit
) {
    val colors = EarnUltimateTheme.colors
    val isRewardedLoading = adState.isButtonLoading(AdFormat.REWARDED)
    val isRewardedShowing = adState.isButtonShowing(AdFormat.REWARDED)
    val isInterstitialLoading = adState.isButtonLoading(AdFormat.INTERSTITIAL)
    val isInterstitialShowing = adState.isButtonShowing(AdFormat.INTERSTITIAL)

    val rewardedLabel = when {
        isRewardedShowing -> stringResource(R.string.ad_showing_label)
        isRewardedLoading -> stringResource(R.string.ad_loading_label)
        else -> stringResource(R.string.btn_show_rewarded_ads)
    }
    val interstitialLabel = when {
        isInterstitialShowing -> stringResource(R.string.ad_showing_label)
        isInterstitialLoading -> stringResource(R.string.ad_loading_label)
        else -> stringResource(R.string.btn_show_interstitial_ads)
    }

    EarnUltimateSectionCard(modifier = Modifier.testTag("live_ads_card")) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 26.dp, bottom = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(
                    if (adState.testMode) R.string.test_mode_heading else R.string.live_mode_heading
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(26.dp))

            AnimatedAdActionButton(
                label = rewardedLabel,
                containerColor = colors.actionBlue,
                isLoading = isRewardedLoading || isRewardedShowing,
                enabled = adState.isButtonEnabled(AdFormat.REWARDED),
                onClick = onShowRewardedAd,
                modifier = Modifier.testTag("show_rewarded_ad_button")
            )

            Spacer(modifier = Modifier.height(18.dp))

            AnimatedAdActionButton(
                label = interstitialLabel,
                containerColor = colors.actionGreen,
                isLoading = isInterstitialLoading || isInterstitialShowing,
                enabled = adState.isButtonEnabled(AdFormat.INTERSTITIAL),
                onClick = onShowInterstitialAd,
                modifier = Modifier.testTag("show_interstitial_ad_button")
            )

            AnimatedVisibility(
                visible = latestFeedback != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                latestFeedback?.let { feedback ->
                    val bannerBg = when {
                        feedback.isError -> colors.feedbackErrorBg
                        feedback.isRewardSuccess -> colors.feedbackSuccessBg
                        else -> colors.vpnNotConnectedBg
                    }
                    val bannerText = when {
                        feedback.isError -> colors.internetDisconnectedText
                        feedback.isRewardSuccess -> colors.internetConnectedText
                        else -> colors.textPrimary
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                            .testTag("ad_feedback_banner"),
                        shape = RoundedCornerShape(16.dp),
                        color = bannerBg
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(feedback.messageResId),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = bannerText,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = onDismissFeedback,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.cd_close_dialog),
                                    tint = bannerText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimatedAdActionButton(
    label: String,
    containerColor: Color,
    isLoading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.97f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "ad_button_scale"
    )

    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = Color.White,
            disabledContainerColor = containerColor.copy(alpha = 0.55f),
            disabledContentColor = Color.White.copy(alpha = 0.9f)
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 2.dp,
            pressedElevation = 0.dp
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .scale(scale)
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontSize = 15.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.9.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun YourStatsCard(statistics: UserStatistics) {
    val colors = EarnUltimateTheme.colors

    EarnUltimateSectionCard(modifier = Modifier.testTag("stats_card")) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp)
        ) {
            Text(
                text = stringResource(R.string.stats_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                StatColumnItem(
                    value = statistics.adsToday.toString(),
                    label = stringResource(R.string.stats_ads_today),
                    valueColor = colors.actionBlue,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("stat_ads_today")
                )
                StatColumnItem(
                    value = statistics.rewards.toString(),
                    label = stringResource(R.string.stats_rewards),
                    valueColor = colors.actionGreen,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("stat_rewards")
                )
                StatColumnItem(
                    value = statistics.totalAds.toString(),
                    label = stringResource(R.string.stats_total_ads),
                    valueColor = colors.actionBlue,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("stat_total_ads")
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            HorizontalDivider(
                thickness = 1.dp,
                color = colors.cardBorder
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("stat_total_requests"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.stats_total_requests),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
                Text(
                    text = statistics.totalAdRequests.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
            }
        }
    }
}

@Composable
private fun StatColumnItem(
    value: String,
    label: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = EarnUltimateTheme.colors
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineLarge,
            fontSize = 28.sp,
            fontWeight = FontWeight.ExtraBold,
            color = valueColor
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 13.sp,
            color = colors.textSecondary,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun CommunityCard(
    onOpenTelegram: () -> Unit,
    onShareApp: () -> Unit
) {
    val colors = EarnUltimateTheme.colors

    EarnUltimateSectionCard(modifier = Modifier.testTag("community_card")) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp)
        ) {
            Text(
                text = stringResource(R.string.community_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = stringResource(R.string.community_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenTelegram,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.5.dp, colors.accentCyan),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = colors.accentCyan
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("telegram_button")
                ) {
                    Text(
                        text = stringResource(R.string.btn_telegram),
                        style = MaterialTheme.typography.labelLarge,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        maxLines = 1
                    )
                }

                OutlinedButton(
                    onClick = onShareApp,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.5.dp, colors.actionBlue),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = colors.actionBlue
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("share_app_button")
                ) {
                    Text(
                        text = stringResource(R.string.btn_share_app),
                        style = MaterialTheme.typography.labelLarge,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomFooterSection(
    onRateApp: () -> Unit,
    onPrivacy: () -> Unit,
    onContact: () -> Unit,
    onOpenTelegram: () -> Unit
) {
    val colors = EarnUltimateTheme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FooterTextAction(
                label = stringResource(R.string.action_rate_app),
                onClick = onRateApp,
                modifier = Modifier.testTag("rate_app_button")
            )
            FooterTextAction(
                label = stringResource(R.string.action_privacy),
                onClick = onPrivacy,
                modifier = Modifier.testTag("privacy_button")
            )
            FooterTextAction(
                label = stringResource(R.string.action_contact),
                onClick = onContact,
                modifier = Modifier.testTag("contact_button")
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpenTelegram)
                .testTag("footer_telegram_link")
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.footer_telegram),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.accentCyan
            )
        }

        Text(
            text = stringResource(R.string.footer_version_ads, UnityAdsConfig.APP_VERSION),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun FooterTextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EarnUltimateTheme.colors
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = colors.textSecondary
        )
    }
}
