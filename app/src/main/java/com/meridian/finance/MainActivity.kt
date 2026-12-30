package com.meridian.finance

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.AutoGraph
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meridian.finance.domain.model.ThemeMode
import com.meridian.finance.notifications.MeridianNotificationManager
import com.meridian.finance.security.BiometricKeystoreManager
import com.meridian.finance.security.CipherInitResult
import com.meridian.finance.security.VaultSessionState
import com.meridian.finance.ui.MeridianViewModel
import com.meridian.finance.ui.screens.DashboardScreen
import com.meridian.finance.ui.screens.ForecastScreen
import com.meridian.finance.ui.screens.ProfileScreen
import com.meridian.finance.ui.screens.VaultLockScreen
import com.meridian.finance.ui.theme.LocalMeridianColors
import com.meridian.finance.ui.theme.MeridianTheme
import kotlinx.coroutines.flow.MutableStateFlow

private enum class MeridianTab(val label: String, val icon: ImageVector) {
    DASHBOARD("Dashboard", Icons.AutoMirrored.Outlined.ShowChart),
    FORECAST("Forecast", Icons.Outlined.AutoGraph),
    PROFILE("Profile", Icons.Outlined.Person)
}

class MainActivity : FragmentActivity() {
    private val pendingNotificationTab = MutableStateFlow<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(MeridianNotificationManager.EXTRA_OPEN_TAB)?.let {
            pendingNotificationTab.value = it
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MeridianApplication
        intent?.getStringExtra(MeridianNotificationManager.EXTRA_OPEN_TAB)?.let {
            pendingNotificationTab.value = it
        }

        setContent {
            val viewModel: MeridianViewModel = viewModel(
                factory = MeridianViewModel.factory(
                    appContext = app,
                    repository = app.portfolioRepository,
                    preferencesRepository = app.preferencesRepository,
                    vaultSessionManager = app.vaultSessionManager,
                    deviceSecurityInspector = app.deviceSecurityInspector,
                    notificationManager = app.notificationManager
                )
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val assetDetailState by viewModel.assetDetailState.collectAsStateWithLifecycle()
            val forecastDetailState by viewModel.forecastDetailState.collectAsStateWithLifecycle()
            val lookupState by viewModel.lookupState.collectAsStateWithLifecycle()
            val vaultState by viewModel.vaultState.collectAsStateWithLifecycle()
            val securityTelemetry by viewModel.securityTelemetry.collectAsStateWithLifecycle()
            val requestedTab by pendingNotificationTab.collectAsStateWithLifecycle()

            val isDark = when (uiState.preferences.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            LaunchedEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    }
                )
            }

            // Apply FLAG_SECURE dynamically when screen privacy is enabled or while vault is locked
            LaunchedEffect(vaultState.config.screenPrivacyEnabled, vaultState.isLocked) {
                if (vaultState.config.screenPrivacyEnabled || vaultState.isLocked) {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE
                    )
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            MeridianTheme(
                themeMode = uiState.preferences.themeMode,
                accentPalette = uiState.preferences.accentPalette
            ) {
                when {
                    !vaultState.isReady -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        }
                    }

                    vaultState.isLocked -> {
                        VaultLockScreen(
                            vaultState = vaultState,
                            onSubmitPin = viewModel::unlockWithPin,
                            onRequestBiometricUnlock = {
                                launchBiometricUnlock(
                                    activity = this@MainActivity,
                                    biometricManager = app.biometricKeystoreManager,
                                    viewModel = viewModel
                                )
                            }
                        )
                    }

                    else -> {
                        MeridianAppShell(
                            viewModel = viewModel,
                            uiState = uiState,
                            assetDetailState = assetDetailState,
                            forecastDetailState = forecastDetailState,
                            lookupState = lookupState,
                            vaultState = vaultState,
                            securityTelemetry = securityTelemetry,
                            requestedTab = requestedTab,
                            onConsumeRequestedTab = { pendingNotificationTab.value = null },
                            onRequestBiometricEnrollment = {
                                launchBiometricEnrollment(
                                    activity = this@MainActivity,
                                    biometricManager = app.biometricKeystoreManager,
                                    viewModel = viewModel
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    private fun launchBiometricUnlock(
        activity: FragmentActivity,
        biometricManager: BiometricKeystoreManager,
        viewModel: MeridianViewModel
    ) {
        viewModel.prepareBiometricUnlockCipher { result ->
            when (result) {
                is CipherInitResult.Ready -> {
                    biometricManager.authenticateWithCrypto(
                        activity = activity,
                        title = "Unlock Meridian Vault",
                        subtitle = "Verify fingerprint to unwrap your SQLCipher database key",
                        negativeButtonText = "Use PIN",
                        cipher = result.cipher,
                        onSuccess = { unlockedCipher ->
                            viewModel.completeBiometricUnlock(unlockedCipher)
                        },
                        onError = { err ->
                            viewModel.showNotice(err)
                        }
                    )
                }
                CipherInitResult.KeyInvalidated -> {
                    viewModel.showNotice("Biometrics changed on device — unlock with PIN to re-link")
                }
                is CipherInitResult.Error -> {
                    viewModel.showNotice(result.message)
                }
            }
        }
    }

    private fun launchBiometricEnrollment(
        activity: FragmentActivity,
        biometricManager: BiometricKeystoreManager,
        viewModel: MeridianViewModel
    ) {
        when (val result = viewModel.prepareBiometricEnrollmentCipher()) {
            is CipherInitResult.Ready -> {
                biometricManager.authenticateWithCrypto(
                    activity = activity,
                    title = "Enable Fingerprint Unlock",
                    subtitle = "Scan your finger to bind the vault key to AndroidKeyStore",
                    negativeButtonText = "Cancel",
                    cipher = result.cipher,
                    onSuccess = { authenticatedCipher ->
                        viewModel.completeBiometricEnrollment(authenticatedCipher)
                    },
                    onError = { err ->
                        viewModel.showNotice(err)
                    }
                )
            }
            CipherInitResult.KeyInvalidated -> {
                viewModel.showNotice("Keystore key invalidated — try again")
            }
            is CipherInitResult.Error -> {
                viewModel.showNotice(result.message)
            }
        }
    }
}

@Composable
private fun MeridianAppShell(
    viewModel: MeridianViewModel,
    uiState: com.meridian.finance.ui.MeridianUiState,
    assetDetailState: com.meridian.finance.ui.AssetDetailUiState?,
    forecastDetailState: com.meridian.finance.ui.ForecastDetailUiState?,
    lookupState: com.meridian.finance.ui.AssetLookupUiState,
    vaultState: VaultSessionState,
    securityTelemetry: com.meridian.finance.security.SecurityTelemetrySnapshot,
    requestedTab: String?,
    onConsumeRequestedTab: () -> Unit,
    onRequestBiometricEnrollment: () -> Unit
) {
    var activeTab by rememberSaveable { mutableStateOf(MeridianTab.DASHBOARD) }
    var openProfileAddSheet by remember { mutableStateOf(false) }
    var pendingEditHolding by remember { mutableStateOf<com.meridian.finance.domain.model.AssetHolding?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(requestedTab) {
        when (requestedTab?.lowercase()) {
            "profile" -> {
                activeTab = MeridianTab.PROFILE
                onConsumeRequestedTab()
            }
            "forecast" -> {
                activeTab = MeridianTab.FORECAST
                onConsumeRequestedTab()
            }
            "dashboard" -> {
                activeTab = MeridianTab.DASHBOARD
                onConsumeRequestedTab()
            }
        }
    }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusMessage()
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            MeridianBottomBar(
                activeTab = activeTab,
                onTabSelected = { activeTab = it }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Crossfade(
                targetState = activeTab,
                animationSpec = tween(durationMillis = 220),
                label = "tab_crossfade"
            ) { tab ->
                when (tab) {
                    MeridianTab.DASHBOARD -> DashboardScreen(
                        uiState = uiState,
                        assetDetailState = assetDetailState,
                        isVaultEncrypted = vaultState.config.encryptionEnabled,
                        onLockVaultNow = viewModel::lockVaultNow,
                        onSelectTimeRange = viewModel::selectTimeRange,
                        onSelectClassFilter = viewModel::selectClassFilter,
                        onToggleBenchmarkOverlay = viewModel::toggleBenchmarkOverlay,
                        onToggleConvertCurrency = viewModel::setConvertToTargetCurrency,
                        onToggleHideBalances = {
                            viewModel.setHideBalances(!uiState.preferences.hideBalances)
                        },
                        onRefreshLive = viewModel::refreshLiveQuotes,
                        onLoadSample = viewModel::loadSamplePortfolio,
                        onDismissSample = viewModel::dismissSampleBanner,
                        onNavigateToProfileAdd = {
                            openProfileAddSheet = true
                            activeTab = MeridianTab.PROFILE
                        },
                        onOpenAssetDetail = viewModel::openAssetDetail,
                        onCloseAssetDetail = viewModel::closeAssetDetail,
                        onSelectDetailTimeRange = viewModel::selectDetailTimeRange,
                        onEditHolding = { holding ->
                            pendingEditHolding = holding
                            activeTab = MeridianTab.PROFILE
                        }
                    )

                    MeridianTab.FORECAST -> ForecastScreen(
                        uiState = uiState,
                        forecastDetailState = forecastDetailState,
                        isVaultEncrypted = vaultState.config.encryptionEnabled,
                        onLockVaultNow = viewModel::lockVaultNow,
                        onToggleHideBalances = {
                            viewModel.setHideBalances(!uiState.preferences.hideBalances)
                        },
                        onRefreshLive = viewModel::refreshLiveQuotes,
                        onSelectHorizon = viewModel::selectForecastHorizon,
                        onToggleConvertCurrency = viewModel::setConvertToTargetCurrency,
                        onNavigateToProfileAdd = {
                            openProfileAddSheet = true
                            activeTab = MeridianTab.PROFILE
                        },
                        onOpenAssetDetail = viewModel::openForecastAssetDetail,
                        onCloseAssetDetail = viewModel::closeForecastAssetDetail,
                        onSelectDetailHorizon = viewModel::selectForecastDetailHorizon,
                        onEditHolding = { holding ->
                            pendingEditHolding = holding
                            activeTab = MeridianTab.PROFILE
                        }
                    )

                    MeridianTab.PROFILE -> ProfileScreen(
                        uiState = uiState,
                        lookupState = lookupState,
                        vaultState = vaultState,
                        securityTelemetry = securityTelemetry,
                        openAddSheetImmediately = openProfileAddSheet,
                        onConsumedOpenAddSheet = { openProfileAddSheet = false },
                        holdingToEditImmediately = pendingEditHolding,
                        onConsumedEditHolding = { pendingEditHolding = null },
                        onThemeModeChanged = viewModel::setThemeMode,
                        onAccentPaletteChanged = viewModel::setAccentPalette,
                        onTargetCurrencyChanged = viewModel::setTargetCurrency,
                        onConvertCurrencyChanged = viewModel::setConvertToTargetCurrency,
                        onHideBalancesChanged = viewModel::setHideBalances,
                        onLiveAutoRefreshChanged = viewModel::setLiveAutoRefresh,
                        onLiveRefreshSecondsChanged = viewModel::setLiveRefreshSeconds,
                        onEquityMeanReversionChanged = viewModel::setEquityMeanReversionEnabled,
                        onRealEstateStabilizationChanged = viewModel::setRealEstateStabilizationEnabled,
                        onCryptoHalvingConfigChanged = viewModel::setCryptoHalvingConfig,
                        onTargetAllocationEnabledChanged = viewModel::setTargetAllocationEnabled,
                        onTargetAllocationsChanged = viewModel::setTargetAllocations,
                        onNotificationPreferencesChanged = viewModel::setNotificationPreferences,
                        onSendTestNotification = viewModel::sendTestNotification,
                        onTickerQueryChanged = viewModel::onTickerQueryChanged,
                        onFetchProjection = viewModel::fetchProjectionForSymbol,
                        onLookupRealEstate = viewModel::lookupRealEstateValuation,
                        onResetLookup = viewModel::resetLookupState,
                        onSaveHolding = viewModel::saveHolding,
                        onDeleteHolding = viewModel::deleteHolding,
                        onSyncEodNow = { viewModel.syncEodNow(silent = false) },
                        onLoadSample = viewModel::loadSamplePortfolio,
                        onClearEodCache = viewModel::clearEodCache,
                        onClearAllHoldings = viewModel::clearAllHoldings,
                        onEnableEncryption = viewModel::enableEncryptionWithPin,
                        onDisableEncryption = viewModel::disableEncryption,
                        onRequestBiometricEnrollment = onRequestBiometricEnrollment,
                        onDisableBiometric = viewModel::disableBiometric,
                        onVerifyPinForAuthZ = viewModel::verifyPinForAuthZ,
                        onChangeVaultPin = viewModel::changeVaultPin,
                        onLockVaultNow = viewModel::lockVaultNow,
                        onScreenPrivacyChanged = viewModel::setScreenPrivacy,
                        onAutoLockSecondsChanged = viewModel::setAutoLockSeconds,
                        onCreateEncryptedBackup = viewModel::createEncryptedBackupBytes,
                        onRestoreEncryptedBackup = viewModel::restoreEncryptedBackup,
                        onExportCsv = viewModel::exportPortfolioCsv,
                        onImportCsv = viewModel::importPortfolioCsv,
                        onShowNotice = viewModel::showNotice
                    )
                }
            }
        }
    }
}

@Composable
private fun MeridianBottomBar(
    activeTab: MeridianTab,
    onTabSelected: (MeridianTab) -> Unit
) {
    val extended = LocalMeridianColors.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extended.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MeridianTab.entries.forEach { tab ->
                val selected = tab == activeTab
                val contentColor = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            else Color.Transparent
                        )
                        .clickable { onTabSelected(tab) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = contentColor,
                        modifier = Modifier.size(21.dp)
                    )
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = contentColor
                    )
                }
            }
        }
    }
}
