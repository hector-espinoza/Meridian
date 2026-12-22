package com.meridian.finance.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meridian.finance.domain.model.AccentPalette
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.AssetLookupResult
import com.meridian.finance.domain.model.CryptoHalvingConfig
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.ThemeMode
import com.meridian.finance.security.EncryptedBackupManager
import com.meridian.finance.security.EnvelopeCryptoEngine
import com.meridian.finance.security.VaultSessionState
import com.meridian.finance.ui.AssetLookupUiState
import com.meridian.finance.ui.MeridianUiState
import com.meridian.finance.ui.components.AuthZPinVerifyDialog
import com.meridian.finance.ui.components.ChangeVaultPinDialog
import com.meridian.finance.ui.components.CreateVaultPinDialog
import com.meridian.finance.ui.components.ExportBackupPassphraseDialog
import com.meridian.finance.ui.components.ImportBackupPassphraseDialog
import com.meridian.finance.ui.components.SleekCard
import com.meridian.finance.ui.theme.LocalMeridianColors
import com.meridian.finance.ui.util.Formatters
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val profileVestDateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

private enum class QuantityEditMode(val label: String) {
    SET_TOTAL("Set Total"),
    BUY_ADD("+ Buy / Add"),
    SELL_REDUCE("- Sell")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    uiState: MeridianUiState,
    lookupState: AssetLookupUiState,
    vaultState: VaultSessionState,
    openAddSheetImmediately: Boolean,
    onConsumedOpenAddSheet: () -> Unit,
    holdingToEditImmediately: AssetHolding?,
    onConsumedEditHolding: () -> Unit,
    onThemeModeChanged: (ThemeMode) -> Unit,
    onAccentPaletteChanged: (AccentPalette) -> Unit,
    onTargetCurrencyChanged: (CurrencyCode) -> Unit,
    onConvertCurrencyChanged: (Boolean) -> Unit,
    onHideBalancesChanged: (Boolean) -> Unit,
    onLiveAutoRefreshChanged: (Boolean) -> Unit,
    onLiveRefreshSecondsChanged: (Int) -> Unit,
    onIncludeVestingInDashboardChanged: (Boolean) -> Unit,
    onIncludeVestingInForecastChanged: (Boolean) -> Unit,
    onEquityMeanReversionChanged: (Boolean) -> Unit,
    onCryptoHalvingConfigChanged: (CryptoHalvingConfig) -> Unit,
    onTickerQueryChanged: (String, AssetClass) -> Unit,
    onFetchProjection: (String, AssetClass, (AssetLookupResult) -> Unit) -> Unit,
    onResetLookup: () -> Unit,
    onSaveHolding: (AssetHolding) -> Unit,
    onDeleteHolding: (Long) -> Unit,
    onSyncEodNow: () -> Unit,
    onLoadSample: () -> Unit,
    onClearEodCache: () -> Unit,
    onClearAllHoldings: () -> Unit,
    onEnableEncryption: (CharArray, (Result<Unit>) -> Unit) -> Unit,
    onDisableEncryption: ((Result<Unit>) -> Unit) -> Unit,
    onRequestBiometricEnrollment: () -> Unit,
    onDisableBiometric: () -> Unit,
    onVerifyPinForAuthZ: (CharArray, (Boolean) -> Unit) -> Unit,
    onChangeVaultPin: (CharArray, CharArray, (Result<Unit>) -> Unit) -> Unit,
    onLockVaultNow: () -> Unit,
    onScreenPrivacyChanged: (Boolean) -> Unit,
    onAutoLockSecondsChanged: (Int) -> Unit,
    onCreateEncryptedBackup: (CharArray, (Result<ByteArray>) -> Unit) -> Unit,
    onRestoreEncryptedBackup: (ByteArray, CharArray, Boolean, (Result<Int>) -> Unit) -> Unit,
    onShowNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val extended = LocalMeridianColors.current
    val prefs = uiState.preferences
    val vaultCfg = vaultState.config

    var showAssetSheet by remember { mutableStateOf(false) }
    var editingHolding by remember { mutableStateOf<AssetHolding?>(null) }
    var showCurrencyDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    var showCreatePinDialog by remember { mutableStateOf(false) }
    var showChangePinDialog by remember { mutableStateOf(false) }
    var changePinError by remember { mutableStateOf<String?>(null) }
    var authZAction by remember { mutableStateOf<String?>(null) } // "DISABLE_ENC" or "RESET_ALL"
    var authZError by remember { mutableStateOf<String?>(null) }

    var showExportBackupDialog by remember { mutableStateOf(false) }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingImportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var importBackupError by remember { mutableStateOf<String?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        val data = pendingExportBytes
        pendingExportBytes = null
        if (uri == null || data == null) {
            EnvelopeCryptoEngine.zeroize(data)
            return@rememberLauncherForActivityResult
        }
        val written = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(data)
                out.flush()
            } ?: error("Unable to open destination file")
        }
        EnvelopeCryptoEngine.zeroize(data)
        if (written.isSuccess) {
            onShowNotice("Encrypted .meridian backup saved")
        } else {
            onShowNotice(written.exceptionOrNull()?.message ?: "Failed to save backup file")
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val readResult = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(chunk)
                    if (read <= 0) break
                    total += read
                    if (total > EncryptedBackupManager.MAX_BACKUP_BYTES) {
                        error("Backup file exceeds the 5 MB limit")
                    }
                    buffer.write(chunk, 0, read)
                }
                buffer.toByteArray()
            } ?: error("Unable to read selected file")
        }
        readResult.onSuccess { bytes ->
            importBackupError = null
            pendingImportBytes = bytes
        }.onFailure { err ->
            onShowNotice(err.message ?: "Unable to read backup file")
        }
    }

    LaunchedEffect(openAddSheetImmediately) {
        if (openAddSheetImmediately) {
            editingHolding = null
            onResetLookup()
            showAssetSheet = true
            onConsumedOpenAddSheet()
        }
    }

    LaunchedEffect(holdingToEditImmediately) {
        if (holdingToEditImmediately != null) {
            editingHolding = holdingToEditImmediately
            onResetLookup()
            showAssetSheet = true
            onConsumedEditHolding()
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Profile & Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Holdings, vesting, crypto cycles, theme & vault",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Holdings Management Card
        item {
            SleekCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Assets & Holdings",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Tap any holding to edit, buy more, or set vesting",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = {
                            editingHolding = null
                            onResetLookup()
                            showAssetSheet = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add")
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (uiState.holdings.isEmpty()) {
                    Text(
                        text = "No assets configured yet. Tap Add to look up a stock, ETF, crypto ticker, or add cash/bonds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    uiState.holdings.forEachIndexed { idx, holding ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    editingHolding = holding
                                    onResetLookup()
                                    showAssetSheet = true
                                }
                                .padding(vertical = 10.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(extended.colorForClass(holding.assetClass))
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = holding.symbol,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${Formatters.formatAnnualRate(holding.projectedAnnualRate)}/yr",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (holding.isUnvestedEquity) {
                                        Text(
                                            text = "Vesting",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                if (holding.isUnvestedEquity) {
                                    val vestDateStr = holding.vestingEpochDay?.let {
                                        LocalDate.ofEpochDay(it).format(profileVestDateFmt)
                                    } ?: "No date"
                                    val taxPct = (holding.taxWithholdingPercent * 100.0).toInt()
                                    Text(
                                        text = "${Formatters.formatQuantity(holding.quantity)} gross → ${Formatters.formatQuantity(holding.effectiveQuantity)} net ($taxPct% tax)",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Vests $vestDateStr · Auto-merges into vested ${holding.symbol}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else {
                                    Text(
                                        text = "${Formatters.formatQuantity(holding.quantity)} · ${holding.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = holding.rateSource,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    editingHolding = holding
                                    onResetLookup()
                                    showAssetSheet = true
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Edit ${holding.symbol}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            IconButton(onClick = { onDeleteHolding(holding.id) }) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete ${holding.symbol}",
                                    tint = extended.negative.copy(alpha = 0.85f),
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        if (idx < uiState.holdings.lastIndex) {
                            HorizontalDivider(color = extended.cardBorder.copy(alpha = 0.6f))
                        }
                    }
                }
            }
        }

        // Equity Vesting & Forecast Projection Rules Card
        item {
            ProjectionRulesCard(
                includeVestingInDashboard = prefs.includeVestingInDashboard,
                includeVestingInForecast = prefs.includeVestingInForecast,
                equityMeanReversionEnabled = prefs.equityMeanReversionEnabled,
                cryptoHalvingConfig = prefs.cryptoHalvingConfig,
                onIncludeVestingInDashboardChanged = onIncludeVestingInDashboardChanged,
                onIncludeVestingInForecastChanged = onIncludeVestingInForecastChanged,
                onEquityMeanReversionChanged = onEquityMeanReversionChanged,
                onCryptoHalvingConfigChanged = onCryptoHalvingConfigChanged
            )
        }

        // Appearance: Theme Mode & Color Palette
        item {
            SleekCard {
                Text(
                    text = "Appearance",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Theme Mode",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        val selected = prefs.themeMode == mode
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onThemeModeChanged(mode) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else extended.cardBorder
                            )
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Color Palette",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccentPalette.entries.forEach { palette ->
                        val selected = prefs.accentPalette == palette
                        val swatchColor = when (palette) {
                            AccentPalette.OBSIDIAN_EMERALD -> Color(0xFF10B981)
                            AccentPalette.NORDIC_SAPPHIRE -> Color(0xFF3B82F6)
                            AccentPalette.WARM_AMBER -> Color(0xFFF59E0B)
                            AccentPalette.MONOCHROME_SLATE -> Color(0xFF94A3B8)
                            AccentPalette.DYNAMIC_YOU -> Color(0xFF8B5CF6)
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onAccentPaletteChanged(palette) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else extended.cardBorder
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(swatchColor)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = palette.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = palette.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (selected) {
                                    Text(
                                        text = "Active",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Currency & Live Preferences Card
        item {
            SleekCard {
                Text(
                    text = "Currency & Display",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Convert USD to ${prefs.targetCurrency.code}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "1 USD = ${
                                String.format(
                                    Locale.US,
                                    if (prefs.targetCurrency.fractionDigits == 0) "%.2f" else "%.4f",
                                    uiState.targetCurrencyRateFromUsd
                                )
                            } ${prefs.targetCurrency.code} · ${uiState.fxSource}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.convertToTargetCurrency,
                        onCheckedChange = onConvertCurrencyChanged
                    )
                }

                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.6f),
                    modifier = Modifier.padding(vertical = 10.dp)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showCurrencyDialog = true }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Target Conversion Currency",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${prefs.targetCurrency.displayName} (pulled live from USD)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "${prefs.targetCurrency.symbol.trim()} ${prefs.targetCurrency.code}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.6f),
                    modifier = Modifier.padding(vertical = 10.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hide Balances",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Mask portfolio totals in public spaces",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.hideBalances,
                        onCheckedChange = onHideBalancesChanged
                    )
                }

                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.6f),
                    modifier = Modifier.padding(vertical = 10.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Live Quote Auto-Refresh",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Kept strictly in memory until market close",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.liveAutoRefreshEnabled,
                        onCheckedChange = onLiveAutoRefreshChanged
                    )
                }

                if (prefs.liveAutoRefreshEnabled) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15, 30, 60).forEach { seconds ->
                            val selected = prefs.liveRefreshSeconds == seconds
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onLiveRefreshSecondsChanged(seconds) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                }
                            ) {
                                Text(
                                    text = "${seconds}s",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Security & Encryption Vault Card
        item {
            SleekCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Security & Encryption",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (vaultCfg.encryptionEnabled) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Text(
                            text = if (vaultCfg.encryptionEnabled) "AES-256 Active" else "Standard",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (vaultCfg.encryptionEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Master SQLCipher Encryption Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Database Encryption (SQLCipher)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (vaultCfg.encryptionEnabled) {
                                "256-bit DEK wrapped by PBKDF2 PIN (210k rounds)"
                            } else {
                                "Encrypt local database with PIN + hardware biometrics"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = vaultCfg.encryptionEnabled,
                        enabled = !vaultState.isBusy,
                        onCheckedChange = { wantEncrypted ->
                            if (wantEncrypted) {
                                showCreatePinDialog = true
                            } else {
                                authZError = null
                                authZAction = "DISABLE_ENC"
                            }
                        }
                    )
                }

                if (vaultCfg.encryptionEnabled) {
                    HorizontalDivider(
                        color = extended.cardBorder.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 10.dp)
                    )

                    // Hardware Biometric Fingerprint Slot Toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Fingerprint Unlock (CryptoObject)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = when {
                                    !vaultState.biometricAvailable ->
                                        "Class 3 strong biometrics not enrolled on this device"
                                    vaultCfg.biometricInvalidated ->
                                        "Device fingerprints changed — toggle ON to re-bind"
                                    vaultCfg.biometricEnabled ->
                                        "Hardware TEE/StrongBox AES-GCM key active"
                                    else ->
                                        "Bind vault DEK to AndroidKeyStore fingerprint"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (vaultCfg.biometricInvalidated) {
                                    extended.negative
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        Switch(
                            checked = vaultCfg.biometricEnabled,
                            enabled = vaultState.biometricAvailable && !vaultState.isBusy,
                            onCheckedChange = { enableBio ->
                                if (enableBio) {
                                    onRequestBiometricEnrollment()
                                } else {
                                    onDisableBiometric()
                                }
                            }
                        )
                    }

                    HorizontalDivider(
                        color = extended.cardBorder.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 10.dp)
                    )

                    // Screen Privacy (FLAG_SECURE)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Screen Privacy (FLAG_SECURE)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Block screenshots and hide app in Recent Apps",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = vaultCfg.screenPrivacyEnabled,
                            onCheckedChange = onScreenPrivacyChanged
                        )
                    }

                    HorizontalDivider(
                        color = extended.cardBorder.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 10.dp)
                    )

                    // Auto-lock timeout
                    Text(
                        text = "Auto-Lock When Backgrounded",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "Immediate", 60 to "1 min", 300 to "5 min").forEach { (sec, label) ->
                            val selected = vaultCfg.autoLockSeconds == sec
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onAutoLockSecondsChanged(sec) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                changePinError = null
                                showChangePinDialog = true
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Change PIN")
                        }
                        Button(
                            onClick = onLockVaultNow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Lock Now")
                        }
                    }
                }
            }
        }

        // Local Database & Market-Close Sync Card
        item {
            SleekCard {
                Text(
                    text = "Local EOD Database",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (vaultCfg.encryptionEnabled) {
                        "While encrypted, background writes stay locked. Any missed trading days (even 30+ days away) backfill automatically into your SQLCipher vault right after unlock."
                    } else {
                        "Closed market prices sync once daily after 4:15 PM ET via WorkManager. Live intraday quotes are ephemeral and never written to disk."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Last EOD Sync",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = Formatters.formatSyncTimestamp(prefs.lastEodSyncEpochMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onSyncEodNow,
                        enabled = !uiState.isSyncingEod,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (uiState.isSyncingEod) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text("Sync EOD")
                    }
                    OutlinedButton(
                        onClick = onLoadSample,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Load Sample")
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { showExportBackupDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Export Backup")
                    }
                    OutlinedButton(
                        onClick = { importBackupLauncher.launch(arrayOf("*/*")) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Import Backup")
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onClearEodCache,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Clear Cache")
                    }
                    OutlinedButton(
                        onClick = {
                            if (vaultCfg.encryptionEnabled) {
                                authZError = null
                                authZAction = "RESET_ALL"
                            } else {
                                showClearConfirm = true
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Reset All", color = extended.negative)
                    }
                }
            }
        }

        // Privacy & Zero-Sensitive-Data Notice
        item {
            SleekCard {
                Text(
                    text = "Privacy Architecture",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Meridian stores zero sensitive credentials: no brokerage logins, no bank connections, no account numbers, and Android cloud backup is disabled. Enabling Vault Encryption wraps a 256-bit SQLCipher DEK under both your PBKDF2 PIN and optional AndroidKeyStore hardware biometrics. Use Export Backup to create an AES-256-GCM encrypted .meridian file for device migrations.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    if (showAssetSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showAssetSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            AddEditAssetSheetContent(
                initialHolding = editingHolding,
                lookupState = lookupState,
                onTickerQueryChanged = onTickerQueryChanged,
                onFetchProjection = onFetchProjection,
                onSave = { holding ->
                    onSaveHolding(holding)
                    showAssetSheet = false
                },
                onCancel = { showAssetSheet = false }
            )
        }
    }

    if (showCurrencyDialog) {
        AlertDialog(
            onDismissRequest = { showCurrencyDialog = false },
            title = { Text("Target Conversion Currency") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    CurrencyCode.conversionTargets.forEach { code ->
                        val selected = code == prefs.targetCurrency
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                    else Color.Transparent
                                )
                                .clickable {
                                    onTargetCurrencyChanged(code)
                                    showCurrencyDialog = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "${code.code} · ${code.displayName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = code.symbol.trim(),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCurrencyDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Reset all holdings?") },
            text = {
                Text("This removes all saved assets and local closed-market history from your device.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAllHoldings()
                        showClearConfirm = false
                    }
                ) {
                    Text("Reset", color = extended.negative)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showCreatePinDialog) {
        CreateVaultPinDialog(
            onDismiss = { showCreatePinDialog = false },
            onConfirmPin = { pin ->
                showCreatePinDialog = false
                onEnableEncryption(pin) {}
            }
        )
    }

    if (showChangePinDialog) {
        ChangeVaultPinDialog(
            errorMessage = changePinError,
            onDismiss = { showChangePinDialog = false },
            onSubmitChange = { currentPin, newPin ->
                onChangeVaultPin(currentPin, newPin) { res ->
                    if (res.isSuccess) {
                        showChangePinDialog = false
                        changePinError = null
                    } else {
                        changePinError = res.exceptionOrNull()?.message ?: "Unable to update PIN"
                    }
                }
            }
        )
    }

    authZAction?.let { action ->
        val isDisable = action == "DISABLE_ENC"
        AuthZPinVerifyDialog(
            title = if (isDisable) "Authorize Decryption" else "Authorize Holdings Reset",
            description = if (isDisable) {
                "Enter your current 6-digit PIN to decrypt the SQLCipher database back to standard storage and remove vault keys."
            } else {
                "Enter your current 6-digit PIN to permanently erase all holdings and closed-market history."
            },
            confirmLabel = if (isDisable) "Decrypt" else "Reset All",
            errorMessage = authZError,
            onDismiss = { authZAction = null; authZError = null },
            onVerifyPin = { pin ->
                onVerifyPinForAuthZ(pin) { verified ->
                    if (verified) {
                        authZAction = null
                        authZError = null
                        if (isDisable) {
                            onDisableEncryption {}
                        } else {
                            onClearAllHoldings()
                        }
                    } else {
                        authZError = "Incorrect PIN — authorization denied"
                    }
                }
            }
        )
    }

    if (showExportBackupDialog) {
        ExportBackupPassphraseDialog(
            onDismiss = { showExportBackupDialog = false },
            onConfirmPassphrase = { passphrase ->
                showExportBackupDialog = false
                onCreateEncryptedBackup(passphrase) { res ->
                    res.onSuccess { bytes ->
                        pendingExportBytes = bytes
                        val fileName = "meridian-backup-${LocalDate.now()}.meridian"
                        exportBackupLauncher.launch(fileName)
                    }.onFailure { err ->
                        onShowNotice(err.message ?: "Failed to encrypt backup")
                    }
                }
            }
        )
    }

    pendingImportBytes?.let { encryptedBytes ->
        ImportBackupPassphraseDialog(
            errorMessage = importBackupError,
            onDismiss = {
                EnvelopeCryptoEngine.zeroize(pendingImportBytes)
                pendingImportBytes = null
                importBackupError = null
            },
            onConfirmImport = { passphrase, replaceExisting ->
                onRestoreEncryptedBackup(encryptedBytes, passphrase, replaceExisting) { res ->
                    if (res.isSuccess) {
                        EnvelopeCryptoEngine.zeroize(pendingImportBytes)
                        pendingImportBytes = null
                        importBackupError = null
                    } else {
                        importBackupError = res.exceptionOrNull()?.message
                            ?: "Incorrect passphrase or invalid backup file"
                    }
                }
            }
        )
    }
}

@Composable
private fun ProjectionRulesCard(
    includeVestingInDashboard: Boolean,
    includeVestingInForecast: Boolean,
    equityMeanReversionEnabled: Boolean,
    cryptoHalvingConfig: CryptoHalvingConfig,
    onIncludeVestingInDashboardChanged: (Boolean) -> Unit,
    onIncludeVestingInForecastChanged: (Boolean) -> Unit,
    onEquityMeanReversionChanged: (Boolean) -> Unit,
    onCryptoHalvingConfigChanged: (CryptoHalvingConfig) -> Unit
) {
    val extended = LocalMeridianColors.current

    var startYearText by remember(cryptoHalvingConfig.startYear) {
        mutableStateOf(cryptoHalvingConfig.startYear.toString())
    }
    var startMonth by remember(cryptoHalvingConfig.startMonth) {
        mutableStateOf(cryptoHalvingConfig.startMonth)
    }
    var multiplierText by remember(cryptoHalvingConfig.bullPeakMultiplier) {
        mutableStateOf(String.format(Locale.US, "%.1f", cryptoHalvingConfig.bullPeakMultiplier))
    }
    var peakYearsText by remember(cryptoHalvingConfig.peakHoldYears) {
        mutableStateOf(String.format(Locale.US, "%.1f", cryptoHalvingConfig.peakHoldYears))
    }
    var drawdownPctText by remember(cryptoHalvingConfig.drawdownPercent) {
        mutableStateOf(String.format(Locale.US, "%.0f", cryptoHalvingConfig.drawdownPercent * 100.0))
    }
    var floorYearsText by remember(cryptoHalvingConfig.floorHoldYears) {
        mutableStateOf(String.format(Locale.US, "%.1f", cryptoHalvingConfig.floorHoldYears))
    }
    var cycleError by remember { mutableStateOf<String?>(null) }

    SleekCard {
        Text(
            text = "Equity Vesting & Projections",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Control how unvested grants, equity compounding, and crypto halving cycles behave",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(14.dp))

        // Vesting in Dashboard toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Count Vesting Equity in Dashboard",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Include net after-tax unvested equity in Total Assets",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = includeVestingInDashboard,
                onCheckedChange = onIncludeVestingInDashboardChanged
            )
        }

        HorizontalDivider(
            color = extended.cardBorder.copy(alpha = 0.6f),
            modifier = Modifier.padding(vertical = 10.dp)
        )

        // Vesting in Forecast toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Count Vesting Equity in Forecast",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Grants step into Forecast on their vesting date (net of tax)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = includeVestingInForecast,
                onCheckedChange = onIncludeVestingInForecastChanged
            )
        }

        HorizontalDivider(
            color = extended.cardBorder.copy(alpha = 0.6f),
            modifier = Modifier.padding(vertical = 10.dp)
        )

        // Equity Mean-Reversion Realism toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Mean-Reverting Equity Realism",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (equityMeanReversionEnabled) {
                        "Full asset rate Y1–3, then tapers high rates toward 10%/yr"
                    } else {
                        "Pure uncapped cumulative compounding every year"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = equityMeanReversionEnabled,
                onCheckedChange = onEquityMeanReversionChanged
            )
        }

        HorizontalDivider(
            color = extended.cardBorder.copy(alpha = 0.6f),
            modifier = Modifier.padding(vertical = 10.dp)
        )

        // Crypto 4-Year Halving Cycle Simulator
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Crypto Halving Cycle Simulation",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (cryptoHalvingConfig.enabled) {
                        val cyc = String.format(Locale.US, "%.1f", cryptoHalvingConfig.cycleLengthYears)
                        val mult = String.format(Locale.US, "%.1fx", cryptoHalvingConfig.bullPeakMultiplier)
                        val drop = (cryptoHalvingConfig.drawdownPercent * 100.0).toInt()
                        val net = String.format(Locale.US, "%.2fx", cryptoHalvingConfig.netCycleMultiplier)
                        "${cyc}Y cycle · $mult peak → -$drop% floor · Net $net/cycle"
                    } else {
                        "Using standard annual rate for crypto projections"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = cryptoHalvingConfig.enabled,
                onCheckedChange = { enabled ->
                    onCryptoHalvingConfigChanged(cryptoHalvingConfig.copy(enabled = enabled))
                }
            )
        }

        if (cryptoHalvingConfig.enabled) {
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = startYearText,
                    onValueChange = {
                        startYearText = it.filter(Char::isDigit).take(4)
                        cycleError = null
                    },
                    label = { Text("Cycle Start Year") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )

                val monthLabel = Month.of(startMonth.coerceIn(1, 12))
                    .getDisplayName(TextStyle.SHORT, Locale.US)
                OutlinedButton(
                    onClick = {
                        startMonth = if (startMonth >= 12) 1 else startMonth + 1
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(0.85f)
                        .height(54.dp)
                ) {
                    Text("Start: $monthLabel")
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = multiplierText,
                    onValueChange = {
                        multiplierText = it
                        cycleError = null
                    },
                    label = { Text("Rally Peak (x)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = peakYearsText,
                    onValueChange = {
                        peakYearsText = it
                        cycleError = null
                    },
                    label = { Text("Peak Hold (yrs)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = drawdownPctText,
                    onValueChange = {
                        drawdownPctText = it
                        cycleError = null
                    },
                    label = { Text("Drawdown (%)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = floorYearsText,
                    onValueChange = {
                        floorYearsText = it
                        cycleError = null
                    },
                    label = { Text("Floor Hold (yrs)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }

            cycleError?.let { err ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val defaults = CryptoHalvingConfig(enabled = true)
                        startYearText = defaults.startYear.toString()
                        startMonth = defaults.startMonth
                        multiplierText = String.format(Locale.US, "%.1f", defaults.bullPeakMultiplier)
                        peakYearsText = String.format(Locale.US, "%.1f", defaults.peakHoldYears)
                        drawdownPctText = String.format(Locale.US, "%.0f", defaults.drawdownPercent * 100.0)
                        floorYearsText = String.format(Locale.US, "%.1f", defaults.floorHoldYears)
                        cycleError = null
                        onCryptoHalvingConfigChanged(defaults)
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Reset 4Y Default")
                }
                Button(
                    onClick = {
                        val sy = startYearText.toIntOrNull()
                        val mult = multiplierText.trim().toDoubleOrNull()
                        val peakY = peakYearsText.trim().toDoubleOrNull()
                        val dropPct = drawdownPctText.trim().toDoubleOrNull()
                        val floorY = floorYearsText.trim().toDoubleOrNull()

                        when {
                            sy == null || sy !in 2012..2050 ->
                                cycleError = "Enter a start year between 2012 and 2050"
                            mult == null || mult < 1.1 || mult > 20.0 ->
                                cycleError = "Peak multiplier must be between 1.1x and 20x"
                            peakY == null || peakY < 0.25 || peakY > 5.0 ->
                                cycleError = "Peak hold must be between 0.25 and 5 years"
                            dropPct == null || dropPct < 5.0 || dropPct > 95.0 ->
                                cycleError = "Drawdown must be between 5% and 95%"
                            floorY == null || floorY < 0.25 || floorY > 8.0 ->
                                cycleError = "Floor hold must be between 0.25 and 8 years"
                            else -> {
                                cycleError = null
                                onCryptoHalvingConfigChanged(
                                    CryptoHalvingConfig(
                                        enabled = true,
                                        startYear = sy,
                                        startMonth = startMonth,
                                        bullPeakMultiplier = mult,
                                        peakHoldYears = peakY,
                                        drawdownPercent = dropPct / 100.0,
                                        floorHoldYears = floorY
                                    )
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Apply Cycle")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddEditAssetSheetContent(
    initialHolding: AssetHolding?,
    lookupState: AssetLookupUiState,
    onTickerQueryChanged: (String, AssetClass) -> Unit,
    onFetchProjection: (String, AssetClass, (AssetLookupResult) -> Unit) -> Unit,
    onSave: (AssetHolding) -> Unit,
    onCancel: () -> Unit
) {
    val isEditing = initialHolding != null
    var assetClass by remember(initialHolding) {
        mutableStateOf(initialHolding?.assetClass ?: AssetClass.STOCK_ETF)
    }
    var symbol by remember(initialHolding) {
        mutableStateOf(initialHolding?.symbol ?: "")
    }
    var name by remember(initialHolding) {
        mutableStateOf(initialHolding?.name ?: "")
    }
    var quantityEditMode by remember(initialHolding) {
        mutableStateOf(QuantityEditMode.SET_TOTAL)
    }
    var quantityText by remember(initialHolding) {
        mutableStateOf(initialHolding?.quantity?.let { Formatters.formatQuantity(it).replace(",", "") } ?: "")
    }
    var unitPriceText by remember(initialHolding) {
        mutableStateOf(
            when {
                initialHolding != null && initialHolding.lastClosePriceUsd > 0.0 ->
                    String.format(Locale.US, "%.2f", initialHolding.lastClosePriceUsd)
                initialHolding != null && initialHolding.manualUnitPriceUsd > 0.0 ->
                    String.format(Locale.US, "%.2f", initialHolding.manualUnitPriceUsd)
                !assetClass.isMarketTracked -> "1.00"
                else -> ""
            }
        )
    }
    var ratePercentText by remember(initialHolding) {
        mutableStateOf(
            String.format(
                Locale.US,
                "%.1f",
                (initialHolding?.projectedAnnualRate ?: assetClass.defaultAnnualRate) * 100.0
            )
        )
    }
    var rateSource by remember(initialHolding) {
        mutableStateOf(
            initialHolding?.rateSource ?: "Default ${assetClass.shortLabel} benchmark"
        )
    }
    var isVesting by remember(initialHolding) {
        mutableStateOf(initialHolding?.isUnvestedEquity ?: false)
    }
    var vestingEpochDay by remember(initialHolding) {
        mutableStateOf(
            initialHolding?.vestingEpochDay ?: LocalDate.now().plusYears(1).toEpochDay()
        )
    }
    var taxWithholdingText by remember(initialHolding) {
        mutableStateOf(
            String.format(
                Locale.US,
                "%.0f",
                (initialHolding?.taxWithholdingPercent ?: 0.35) * 100.0
            )
        )
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    // Live computed resulting quantity when editing via + Buy / - Sell / Set Total
    val parsedInputQty = quantityText.trim().toDoubleOrNull()
    val resultingQuantity: Double? = when {
        parsedInputQty == null -> null
        initialHolding == null || quantityEditMode == QuantityEditMode.SET_TOTAL -> parsedInputQty
        quantityEditMode == QuantityEditMode.BUY_ADD -> initialHolding.quantity + parsedInputQty
        quantityEditMode == QuantityEditMode.SELL_REDUCE -> initialHolding.quantity - parsedInputQty
        else -> parsedInputQty
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = if (initialHolding == null) "Add Asset" else "Edit ${initialHolding.symbol}",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface
        )

        // Asset class selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AssetClass.entries.forEach { ac ->
                val selected = ac == assetClass
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            assetClass = ac
                            if (ac != AssetClass.STOCK_ETF) {
                                isVesting = false
                            }
                            if (initialHolding == null) {
                                ratePercentText = String.format(Locale.US, "%.1f", ac.defaultAnnualRate * 100.0)
                                rateSource = "Default ${ac.shortLabel} benchmark"
                                if (!ac.isMarketTracked && unitPriceText.isBlank()) {
                                    unitPriceText = "1.00"
                                }
                            }
                        },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    }
                ) {
                    Text(
                        text = ac.shortLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }

        // Ticker / Label + Live Web Projection Query Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = symbol,
                onValueChange = { input ->
                    symbol = input.uppercase(Locale.US)
                    validationError = null
                    onTickerQueryChanged(input, assetClass)
                },
                label = {
                    Text(
                        when (assetClass) {
                            AssetClass.STOCK_ETF -> "Ticker (e.g. VOO, AAPL)"
                            AssetClass.CRYPTO -> "Coin (e.g. BTC-USD, ETH)"
                            AssetClass.CASH_HYSA -> "Label (e.g. HYSA)"
                            AssetClass.BOND_CUSTOM -> "Label (e.g. TBILL)"
                        }
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.weight(1f)
            )

            if (assetClass.isMarketTracked) {
                Button(
                    onClick = {
                        onFetchProjection(symbol, assetClass) { result ->
                            symbol = result.symbol
                            name = result.name
                            assetClass = result.assetClass
                            if (result.currentPriceUsd > 0.0) {
                                unitPriceText = String.format(Locale.US, "%.2f", result.currentPriceUsd)
                            }
                            ratePercentText = String.format(Locale.US, "%.1f", result.projectedAnnualRate * 100.0)
                            rateSource = result.rateSource
                        }
                    },
                    enabled = symbol.isNotBlank() && !lookupState.isFetchingProjection,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(54.dp)
                ) {
                    if (lookupState.isFetchingProjection) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "Lookup live price and projection rate",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Autocomplete suggestions dropdown
        if (lookupState.suggestions.isNotEmpty() && assetClass.isMarketTracked) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    lookupState.suggestions.take(4).forEachIndexed { idx, suggestion ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    symbol = suggestion.symbol
                                    name = suggestion.name
                                    assetClass = suggestion.assetClass
                                    onFetchProjection(suggestion.symbol, suggestion.assetClass) { result ->
                                        symbol = result.symbol
                                        name = result.name
                                        if (result.currentPriceUsd > 0.0) {
                                            unitPriceText = String.format(Locale.US, "%.2f", result.currentPriceUsd)
                                        }
                                        ratePercentText = String.format(
                                            Locale.US,
                                            "%.1f",
                                            result.projectedAnnualRate * 100.0
                                        )
                                        rateSource = result.rateSource
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = suggestion.symbol,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = suggestion.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = suggestion.exchange,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (idx < lookupState.suggestions.take(4).lastIndex) {
                            HorizontalDivider(color = LocalMeridianColors.current.cardBorder)
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Display Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        // Quick position adjustment bar when editing an existing holding (+ Buy / - Sell / Set Total)
        if (initialHolding != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuantityEditMode.entries.forEach { mode ->
                    val selected = quantityEditMode == mode
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                quantityEditMode = mode
                                validationError = null
                                quantityText = if (mode == QuantityEditMode.SET_TOTAL) {
                                    Formatters.formatQuantity(initialHolding.quantity).replace(",", "")
                                } else {
                                    ""
                                }
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        }
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val qtyLabel = when {
                isEditing && quantityEditMode == QuantityEditMode.BUY_ADD ->
                    if (assetClass == AssetClass.CASH_HYSA) "Add Amount" else "Qty Bought"
                isEditing && quantityEditMode == QuantityEditMode.SELL_REDUCE ->
                    if (assetClass == AssetClass.CASH_HYSA) "Withdraw" else "Qty Sold"
                assetClass == AssetClass.CASH_HYSA -> "Amount (USD)"
                else -> if (isVesting) "Gross Shares" else "Quantity"
            }
            OutlinedTextField(
                value = quantityText,
                onValueChange = {
                    quantityText = it
                    validationError = null
                },
                label = { Text(qtyLabel) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )

            OutlinedTextField(
                value = unitPriceText,
                onValueChange = { unitPriceText = it },
                label = { Text("Unit Price (USD)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
        }

        if (initialHolding != null && quantityEditMode != QuantityEditMode.SET_TOTAL) {
            val opSymbol = if (quantityEditMode == QuantityEditMode.BUY_ADD) "+" else "−"
            val previewText = if (parsedInputQty != null && parsedInputQty > 0.0 && resultingQuantity != null) {
                "Current ${Formatters.formatQuantity(initialHolding.quantity)} $opSymbol ${Formatters.formatQuantity(parsedInputQty)} → New total: ${Formatters.formatQuantity(resultingQuantity.coerceAtLeast(0.0))}"
            } else {
                "Current holding: ${Formatters.formatQuantity(initialHolding.quantity)}"
            }
            Text(
                text = previewText,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary
            )
        }

        // Equity Vesting Controls (only for Stocks & ETFs)
        if (assetClass == AssetClass.STOCK_ETF) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(1.dp, LocalMeridianColors.current.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Equity Status",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(false to "Vested", true to "Vesting").forEach { (vestOption, label) ->
                            val selected = isVesting == vestOption
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        isVesting = vestOption
                                        validationError = null
                                    },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else LocalMeridianColors.current.cardBorder
                                )
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (isVesting) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { showDatePicker = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1.15f)
                                    .height(54.dp)
                            ) {
                                val dateStr = LocalDate.ofEpochDay(vestingEpochDay).format(profileVestDateFmt)
                                Text("Vest: $dateStr")
                            }

                            OutlinedTextField(
                                value = taxWithholdingText,
                                onValueChange = {
                                    taxWithholdingText = it
                                    validationError = null
                                },
                                label = { Text("Tax (%)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(0.85f)
                            )
                        }

                        val taxPctVal = (taxWithholdingText.trim().toDoubleOrNull() ?: 35.0).coerceIn(0.0, 90.0)
                        val grossPreview = resultingQuantity?.takeIf { it > 0.0 }
                        val netInfo = if (grossPreview != null) {
                            val netPreview = grossPreview * (1.0 - taxPctVal / 100.0)
                            "${Formatters.formatQuantity(grossPreview)} gross → ${Formatters.formatQuantity(netPreview)} net shares after ${taxPctVal.toInt()}% tax · merges into vested ${symbol.ifBlank { "equity" }} on vest date"
                        } else {
                            "Default 35% sell-to-cover withholding · net shares auto-merge into vested equity on vest date"
                        }
                        Text(
                            text = netInfo,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = ratePercentText,
            onValueChange = {
                ratePercentText = it
                rateSource = "Custom user rate"
            },
            label = { Text("Avg Projected Annual Rate (%)") },
            supportingText = {
                Text(
                    text = lookupState.error ?: "Source: $rateSource",
                    style = MaterialTheme.typography.labelSmall
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
        )

        validationError?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text("Cancel")
            }
            Button(
                onClick = {
                    val cleanSymbol = symbol.trim().uppercase(Locale.US)
                    val inputQty = quantityText.trim().toDoubleOrNull()
                    val finalQty = resultingQuantity
                    val ratePct = ratePercentText.trim().toDoubleOrNull()
                    val unitPrice = unitPriceText.trim().toDoubleOrNull()
                        ?: if (!assetClass.isMarketTracked) 1.0 else 0.0
                    val taxPct = taxWithholdingText.trim().toDoubleOrNull()

                    when {
                        cleanSymbol.isBlank() -> validationError = "Enter a ticker or asset label"
                        inputQty == null || inputQty <= 0.0 ->
                            validationError = "Enter a valid positive quantity"
                        finalQty == null || finalQty <= 0.0 ->
                            validationError = "Resulting quantity must be greater than zero"
                        ratePct == null -> validationError = "Enter a valid annual rate percentage"
                        assetClass == AssetClass.STOCK_ETF && isVesting && (taxPct == null || taxPct < 0.0 || taxPct > 90.0) ->
                            validationError = "Enter tax withholding between 0% and 90%"
                        else -> {
                            val normalizedSymbol = if (assetClass == AssetClass.CRYPTO && !cleanSymbol.contains("-")) {
                                "$cleanSymbol-USD"
                            } else {
                                cleanSymbol
                            }
                            val equityVesting = assetClass == AssetClass.STOCK_ETF && isVesting
                            onSave(
                                AssetHolding(
                                    id = initialHolding?.id ?: 0L,
                                    symbol = normalizedSymbol,
                                    name = name.trim().ifBlank { normalizedSymbol },
                                    assetClass = assetClass,
                                    quantity = finalQty,
                                    projectedAnnualRate = (ratePct / 100.0).coerceIn(-0.50, 1.0),
                                    rateSource = rateSource,
                                    manualUnitPriceUsd = unitPrice,
                                    lastClosePriceUsd = if (unitPrice > 0.0) unitPrice else (initialHolding?.lastClosePriceUsd ?: 0.0),
                                    lastCloseEpochDay = initialHolding?.lastCloseEpochDay ?: 0L,
                                    createdAtEpochMs = initialHolding?.createdAtEpochMs ?: System.currentTimeMillis(),
                                    isVesting = equityVesting,
                                    vestingEpochDay = if (equityVesting) vestingEpochDay else null,
                                    taxWithholdingPercent = if (equityVesting) ((taxPct ?: 35.0) / 100.0) else 0.35
                                )
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(if (initialHolding == null) "Save Asset" else "Update")
            }
        }
    }

    if (showDatePicker) {
        val initialMillis = LocalDate.ofEpochDay(vestingEpochDay)
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { selectedMs ->
                            vestingEpochDay = Instant.ofEpochMilli(selectedMs)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .toEpochDay()
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}
