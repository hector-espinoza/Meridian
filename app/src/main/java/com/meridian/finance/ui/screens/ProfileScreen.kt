package com.meridian.finance.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.core.content.ContextCompat
import com.meridian.finance.domain.calculator.PortfolioCalculator
import com.meridian.finance.domain.model.AccentPalette
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.AssetLookupResult
import com.meridian.finance.domain.model.CryptoHalvingConfig
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.NotificationPreferences
import com.meridian.finance.domain.model.PropertyCountry
import com.meridian.finance.domain.model.RealEstateLookupResult
import com.meridian.finance.domain.model.ThemeMode
import com.meridian.finance.domain.csv.CsvImportResult
import com.meridian.finance.domain.csv.PortfolioCsvCodec
import com.meridian.finance.security.EncryptedBackupManager
import com.meridian.finance.security.EnvelopeCryptoEngine
import com.meridian.finance.security.SecurityTelemetrySnapshot
import com.meridian.finance.security.VaultSessionState
import com.meridian.finance.ui.AssetLookupUiState
import com.meridian.finance.ui.MeridianUiState
import com.meridian.finance.ui.components.AuthZPinVerifyDialog
import com.meridian.finance.ui.components.ChangeVaultPinDialog
import com.meridian.finance.ui.components.CreateVaultPinDialog
import com.meridian.finance.ui.components.ExportBackupPassphraseDialog
import com.meridian.finance.ui.components.ImportBackupPassphraseDialog
import com.meridian.finance.ui.components.MeridianAlertDialog
import com.meridian.finance.ui.components.MeridianOutlinedButton
import com.meridian.finance.ui.components.MeridianPrimaryButton
import com.meridian.finance.ui.components.MeridianScreenHeader
import com.meridian.finance.ui.components.MeridianSwitch
import com.meridian.finance.ui.components.MeridianTextField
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
    securityTelemetry: SecurityTelemetrySnapshot,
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
    onEquityMeanReversionChanged: (Boolean) -> Unit,
    onRealEstateStabilizationChanged: (Boolean) -> Unit,
    onCryptoHalvingConfigChanged: (CryptoHalvingConfig) -> Unit,
    onTargetAllocationEnabledChanged: (Boolean) -> Unit,
    onTargetAllocationsChanged: (Map<AssetClass, Double>) -> Unit,
    onNotificationPreferencesChanged: (NotificationPreferences) -> Unit,
    onSendTestNotification: () -> Unit,
    onTickerQueryChanged: (String, AssetClass) -> Unit,
    onFetchProjection: (String, AssetClass, (AssetLookupResult) -> Unit) -> Unit,
    onLookupRealEstate: (String, PropertyCountry, (RealEstateLookupResult) -> Unit) -> Unit,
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
    onExportCsv: ((Result<String>) -> Unit) -> Unit,
    onImportCsv: (String, Boolean, (Result<CsvImportResult>) -> Unit) -> Unit,
    onShowNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val extended = LocalMeridianColors.current
    val prefs = uiState.preferences
    val vaultCfg = vaultState.config

    var showAssetSheet by remember { mutableStateOf(false) }
    var editingHolding by remember { mutableStateOf<AssetHolding?>(null) }
    var expandedVestingGroups by remember { mutableStateOf(setOf<String>()) }
    var showCurrencyDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showSecurityTelemetry by remember { mutableStateOf(false) }

    var showCreatePinDialog by remember { mutableStateOf(false) }
    var showChangePinDialog by remember { mutableStateOf(false) }
    var changePinError by remember { mutableStateOf<String?>(null) }
    var authZAction by remember { mutableStateOf<String?>(null) } // "DISABLE_ENC" or "RESET_ALL"
    var authZError by remember { mutableStateOf<String?>(null) }

    var showExportBackupDialog by remember { mutableStateOf(false) }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingImportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var importBackupError by remember { mutableStateOf<String?>(null) }

    var pendingExportCsv by remember { mutableStateOf<String?>(null) }
    var pendingImportCsv by remember { mutableStateOf<String?>(null) }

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

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        val csv = pendingExportCsv
        pendingExportCsv = null
        if (uri == null || csv == null) return@rememberLauncherForActivityResult
        val written = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(csv.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Unable to open CSV destination")
        }
        if (written.isSuccess) {
            onShowNotice("Portfolio CSV exported")
        } else {
            onShowNotice(written.exceptionOrNull()?.message ?: "Failed to export CSV")
        }
    }

    val importCsvLauncher = rememberLauncherForActivityResult(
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
                    if (total > PortfolioCsvCodec.MAX_CSV_BYTES) {
                        error("CSV file exceeds the 2 MB limit")
                    }
                    buffer.write(chunk, 0, read)
                }
                buffer.toString(Charsets.UTF_8.name())
            } ?: error("Unable to read selected CSV")
        }
        readResult.onSuccess { text ->
            pendingImportCsv = text
        }.onFailure { err ->
            onShowNotice(err.message ?: "Unable to read CSV file")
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
            MeridianScreenHeader(
                title = "Profile & Settings",
                subtitle = "Holdings, 401(k), real estate, vesting, crypto cycles & vault"
            )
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
                            text = "Tap any holding to edit, buy more, or configure visibility",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    MeridianPrimaryButton(
                        onClick = {
                            editingHolding = null
                            onResetLookup()
                            showAssetSheet = true
                        },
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
                        text = "No assets configured yet. Tap Add to look up a stock, ETF, crypto ticker, 401(k), real estate property, or cash/bonds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val groupedHoldings = remember(uiState.holdings) {
                        PortfolioCalculator.groupHoldingsForDisplay(uiState.holdings)
                    }
                    groupedHoldings.forEachIndexed { idx, group ->
                        if (group.isVestingGroup) {
                            val isExpanded = group.symbol in expandedVestingGroups
                            val toggleExpand = {
                                expandedVestingGroups = if (isExpanded) {
                                    expandedVestingGroups - group.symbol
                                } else {
                                    expandedVestingGroups + group.symbol
                                }
                            }
                            Column(modifier = Modifier.fillMaxWidth()) {
                                val primary = group.primaryHolding
                                if (primary != null) {
                                    ProfileHoldingRowItem(
                                        holding = primary,
                                        fxRateFromUsd = uiState.fxRateFromUsd,
                                        activeCurrency = uiState.activeCurrency,
                                        hideBalances = prefs.hideBalances,
                                        extraBadge = "+${group.vestingTranches.size} vesting",
                                        isGroupExpanded = isExpanded,
                                        onToggleExpand = toggleExpand,
                                        onEdit = {
                                            editingHolding = primary
                                            onResetLookup()
                                            showAssetSheet = true
                                        },
                                        onDelete = { onDeleteHolding(primary.id) }
                                    )
                                } else {
                                    // Multiple vesting tranches for the same ticker with no vested row yet
                                    val first = group.vestingTranches.first()
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable(onClick = toggleExpand)
                                            .padding(top = 10.dp, bottom = 8.dp, start = 2.dp, end = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(extended.colorForClass(first.assetClass))
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = group.symbol,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = "${Formatters.formatAnnualRate(first.projectedAnnualRate)}/yr",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                                ) {
                                                    Text(
                                                        text = "${group.vestingTranches.size} vesting",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                    Icon(
                                                        imageVector = if (isExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                                                        contentDescription = if (isExpanded) "Collapse" else "Expand",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "${Formatters.formatQuantity(group.totalNetVestingShares)} net shares across ${group.vestingTranches.size} grants · tap to ${if (isExpanded) "collapse" else "expand"}",
                                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                // Collapsible nested vesting tranches ordered ascending by vesting date
                                AnimatedVisibility(visible = isExpanded) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 14.dp, bottom = 8.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f))
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        group.vestingTranches.forEachIndexed { tIdx, tranche ->
                                            val vestDateStr = tranche.vestingEpochDay?.let {
                                                LocalDate.ofEpochDay(it).format(profileVestDateFmt)
                                            } ?: "No date"
                                            val taxPct = (tranche.taxWithholdingPercent * 100.0).toInt()
                                            val visTag = visibilityNoteFor(tranche)
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        editingHolding = tranche
                                                        onResetLookup()
                                                        showAssetSheet = true
                                                    }
                                                    .padding(vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Text(
                                                            text = vestDateStr,
                                                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                        Text(
                                                            text = "Vesting",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(6.dp))
                                                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f))
                                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                                        )
                                                        if (visTag != null) {
                                                            Text(
                                                                text = visTag,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                    Text(
                                                        text = "${Formatters.formatQuantity(tranche.quantity)} gross → ${Formatters.formatQuantity(tranche.effectiveQuantity)} net ($taxPct% tax)",
                                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        editingHolding = tranche
                                                        onResetLookup()
                                                        showAssetSheet = true
                                                    },
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Edit,
                                                        contentDescription = "Edit ${tranche.symbol} vesting tranche",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(17.dp)
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { onDeleteHolding(tranche.id) },
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.DeleteOutline,
                                                        contentDescription = "Delete ${tranche.symbol} vesting tranche",
                                                        tint = extended.negative.copy(alpha = 0.85f),
                                                        modifier = Modifier.size(17.dp)
                                                    )
                                                }
                                            }
                                            if (tIdx < group.vestingTranches.lastIndex) {
                                                HorizontalDivider(color = extended.cardBorder.copy(alpha = 0.45f))
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            val singleHolding = group.primaryHolding ?: group.vestingTranches.first()
                            ProfileHoldingRowItem(
                                holding = singleHolding,
                                fxRateFromUsd = uiState.fxRateFromUsd,
                                activeCurrency = uiState.activeCurrency,
                                hideBalances = prefs.hideBalances,
                                extraBadge = null,
                                onEdit = {
                                    editingHolding = singleHolding
                                    onResetLookup()
                                    showAssetSheet = true
                                },
                                onDelete = { onDeleteHolding(singleHolding.id) }
                            )
                        }
                        if (idx < groupedHoldings.lastIndex) {
                            HorizontalDivider(color = extended.cardBorder.copy(alpha = 0.6f))
                        }
                    }
                }
            }
        }

        // Forecast Projection Models Card
        item {
            ProjectionRulesCard(
                equityMeanReversionEnabled = prefs.equityMeanReversionEnabled,
                realEstateStabilizationEnabled = prefs.realEstateStabilizationEnabled,
                cryptoHalvingConfig = prefs.cryptoHalvingConfig,
                onEquityMeanReversionChanged = onEquityMeanReversionChanged,
                onRealEstateStabilizationChanged = onRealEstateStabilizationChanged,
                onCryptoHalvingConfigChanged = onCryptoHalvingConfigChanged
            )
        }

        // Target Allocation & Rebalance Drift Card
        item {
            TargetAllocationCard(
                enabled = prefs.targetAllocationEnabled,
                targets = prefs.targetAllocations,
                onEnabledChanged = onTargetAllocationEnabledChanged,
                onSaveTargets = onTargetAllocationsChanged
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
                    MeridianSwitch(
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
                    MeridianSwitch(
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
                    MeridianSwitch(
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

        // Local Notifications & Alerts Card (Option A Vault Privacy)
        item {
            NotificationsCard(
                notifications = prefs.notifications,
                targetCurrency = prefs.targetCurrency,
                liveTargetRateFromUsd = uiState.targetCurrencyRateFromUsd,
                targetAllocationEnabled = prefs.targetAllocationEnabled,
                isVaultEncrypted = vaultCfg.encryptionEnabled,
                onUpdate = onNotificationPreferencesChanged,
                onSendTest = onSendTestNotification,
                onShowNotice = onShowNotice
            )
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
                    MeridianSwitch(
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
                        MeridianSwitch(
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
                        MeridianSwitch(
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
                        MeridianOutlinedButton(
                            onClick = {
                                changePinError = null
                                showChangePinDialog = true
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Change PIN")
                        }
                        MeridianPrimaryButton(
                            onClick = onLockVaultNow,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Lock Now")
                        }
                    }
                }

                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.6f),
                    modifier = Modifier.padding(vertical = 12.dp)
                )

                // Expandable Hardware Security Telemetry Inspector (Security Lab)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showSecurityTelemetry = !showSecurityTelemetry }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hardware Security Telemetry",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (securityTelemetry.deviceStrongBoxSupported) {
                                "StrongBox SE supported · Inspect live KeyInfo & cipher posture"
                            } else {
                                "Hardware TEE keystore · Inspect live KeyInfo & cipher posture"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        imageVector = if (showSecurityTelemetry) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                        contentDescription = if (showSecurityTelemetry) "Collapse telemetry" else "Expand telemetry",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                AnimatedVisibility(visible = showSecurityTelemetry) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(extended.subtleSurface)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryRow("Device Hardware SE", if (securityTelemetry.deviceStrongBoxSupported) "StrongBox Available" else "TEE Hardware")
                        TelemetryRow("Biometric Key", securityTelemetry.biometricKeyBacking)
                        TelemetryRow("PIN Pepper Key", securityTelemetry.pepperKeyBacking)
                        TelemetryRow("Biometric Sensor", securityTelemetry.biometricStatusLabel)
                        TelemetryRow("Database Cipher", securityTelemetry.databaseCipherSpec)
                        TelemetryRow("Key Derivation", securityTelemetry.kdfSpec)
                        TelemetryRow("FLAG_SECURE", if (securityTelemetry.flagSecureActive) "Enforced" else "Optional / Off")
                        TelemetryRow("Cooldown Policy", securityTelemetry.cooldownPolicyLabel)
                        TelemetryRow("Runtime Build", securityTelemetry.buildPostureLabel)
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
                    MeridianPrimaryButton(
                        onClick = onSyncEodNow,
                        enabled = !uiState.isSyncingEod,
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
                    MeridianOutlinedButton(
                        onClick = onLoadSample,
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
                    MeridianOutlinedButton(
                        onClick = { showExportBackupDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Export Backup")
                    }
                    MeridianOutlinedButton(
                        onClick = { importBackupLauncher.launch(arrayOf("*/*")) },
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
                    MeridianOutlinedButton(
                        onClick = {
                            onExportCsv { res ->
                                res.onSuccess { csv ->
                                    pendingExportCsv = csv
                                    val todayStr = LocalDate.now().toString()
                                    exportCsvLauncher.launch("meridian-holdings-$todayStr.csv")
                                }.onFailure { err ->
                                    onShowNotice(err.message ?: "Failed to generate CSV")
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Export CSV")
                    }
                    MeridianOutlinedButton(
                        onClick = { importCsvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Import CSV")
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MeridianOutlinedButton(
                        onClick = onClearEodCache,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Clear Cache")
                    }
                    MeridianOutlinedButton(
                        onClick = {
                            if (vaultCfg.encryptionEnabled) {
                                authZError = null
                                authZAction = "RESET_ALL"
                            } else {
                                showClearConfirm = true
                            }
                        },
                        isDestructive = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Reset All")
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
                targetCurrency = prefs.targetCurrency,
                targetFxRate = uiState.targetCurrencyRateFromUsd,
                onTickerQueryChanged = onTickerQueryChanged,
                onFetchProjection = onFetchProjection,
                onLookupRealEstate = onLookupRealEstate,
                onSave = { holding ->
                    onSaveHolding(holding)
                    showAssetSheet = false
                },
                onCancel = { showAssetSheet = false }
            )
        }
    }

    if (showCurrencyDialog) {
        MeridianAlertDialog(
            onDismissRequest = { showCurrencyDialog = false },
            title = "Target Conversion Currency",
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
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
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
                MeridianOutlinedButton(
                    onClick = { showCurrencyDialog = false },
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text("Close")
                }
            }
        )
    }

    if (showClearConfirm) {
        MeridianAlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = "Reset all holdings?",
            text = {
                Text(
                    text = "This removes all saved assets and local closed-market history from your device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                MeridianOutlinedButton(
                    onClick = {
                        onClearAllHoldings()
                        showClearConfirm = false
                    },
                    isDestructive = true,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text("Reset")
                }
            },
            dismissButton = {
                MeridianOutlinedButton(
                    onClick = { showClearConfirm = false },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    pendingImportCsv?.let { csvRaw ->
        MeridianAlertDialog(
            onDismissRequest = { pendingImportCsv = null },
            title = "Import Holdings CSV",
            text = {
                Text(
                    text = "Choose whether to merge imported rows alongside your existing holdings or replace your current portfolio.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MeridianOutlinedButton(
                        onClick = {
                            pendingImportCsv = null
                            onImportCsv(csvRaw, true) { res ->
                                res.onFailure { onShowNotice(it.message ?: "CSV import failed") }
                            }
                        },
                        isDestructive = true,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text("Replace All")
                    }
                    MeridianPrimaryButton(
                        onClick = {
                            pendingImportCsv = null
                            onImportCsv(csvRaw, false) { res ->
                                res.onFailure { onShowNotice(it.message ?: "CSV import failed") }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text("Merge")
                    }
                }
            },
            dismissButton = {
                MeridianOutlinedButton(
                    onClick = { pendingImportCsv = null },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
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

private fun visibilityNoteFor(holding: AssetHolding): String? = when {
    !holding.includeInDashboard && !holding.includeInForecast -> "Hidden"
    !holding.includeInDashboard -> "Forecast only"
    !holding.includeInForecast -> "Dashboard only"
    else -> null
}

@Composable
private fun ProfileHoldingRowItem(
    holding: AssetHolding,
    fxRateFromUsd: Double,
    activeCurrency: CurrencyCode,
    hideBalances: Boolean,
    extraBadge: String?,
    isGroupExpanded: Boolean = false,
    onToggleExpand: (() -> Unit)? = null,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val extended = LocalMeridianColors.current
    val visNote = visibilityNoteFor(holding)
    val visSuffix = visNote?.let { " · $it" } ?: ""
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onEdit)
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
                if (extraBadge != null && onToggleExpand != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                            .clickable(onClick = onToggleExpand)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = extraBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Icon(
                            imageVector = if (isGroupExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                            contentDescription = if (isGroupExpanded) "Collapse vesting tranches" else "Expand vesting tranches",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                } else if (extraBadge != null) {
                    Text(
                        text = extraBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                } else if (holding.isUnvestedEquity) {
                    Text(
                        text = "Vesting",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                } else if (holding.isRealEstate) {
                    val reColor = extended.colorForClass(AssetClass.REAL_ESTATE)
                    Text(
                        text = "${holding.propertyCountry.shortLabel} Property",
                        style = MaterialTheme.typography.labelSmall,
                        color = reColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(reColor.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                } else if (holding.isRetirement401k) {
                    val kColor = extended.colorForClass(AssetClass.RETIREMENT_401K)
                    Text(
                        text = if (holding.isRoth401k) "Roth 401(k)" else "401(k)",
                        style = MaterialTheme.typography.labelSmall,
                        color = kColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(kColor.copy(alpha = 0.16f))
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
                    text = "Vests $vestDateStr$visSuffix",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else if (holding.isRealEstate) {
                val eqStr = Formatters.formatWholeCurrency(holding.currentEquityUsd * fxRateFromUsd, activeCurrency, hideBalances)
                val valStr = Formatters.formatWholeCurrency(holding.propertyMarketValueUsd * fxRateFromUsd, activeCurrency, hideBalances)
                val primarySub = if (holding.isMortgaged && holding.effectiveMortgageBalanceUsd > 0.0) {
                    val loanStr = Formatters.formatWholeCurrency(holding.effectiveMortgageBalanceUsd * fxRateFromUsd, activeCurrency, hideBalances)
                    "Equity $eqStr ($valStr − $loanStr loan)"
                } else {
                    "Owned · $valStr · ${holding.name}"
                }
                Text(
                    text = primarySub,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${holding.propertyAddress.ifBlank { holding.rateSource }}$visSuffix",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else if (holding.isRetirement401k) {
                val balStr = Formatters.formatWholeCurrency(holding.retirementBalanceUsd * fxRateFromUsd, activeCurrency, hideBalances)
                val contribMonthly = holding.totalMonthly401kContributionUsd * fxRateFromUsd
                val penTag = if (holding.effective401kPenaltyPercent > 0.0) {
                    " (-${(holding.effective401kPenaltyPercent * 100.0).toInt()}% pen.)"
                } else {
                    ""
                }
                val primarySub = if (contribMonthly > 0.0) {
                    "Net $balStr$penTag · +${Formatters.formatWholeCurrency(contribMonthly, activeCurrency, hideBalances)}/mo"
                } else {
                    "${if (holding.effective401kPenaltyPercent > 0.0) "Net" else "Balance"} $balStr$penTag · ${holding.name}"
                }
                Text(
                    text = primarySub,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val taxLabel = if (holding.isRoth401k) "Roth (After-Tax)" else "Traditional (Pre-Tax)"
                Text(
                    text = "$taxLabel · ${holding.rateSource}$visSuffix",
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
                    text = "${holding.rateSource}$visSuffix",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        IconButton(onClick = onEdit) {
            Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = "Edit ${holding.symbol}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = "Delete ${holding.symbol}",
                tint = extended.negative.copy(alpha = 0.85f),
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun ProjectionRulesCard(
    equityMeanReversionEnabled: Boolean,
    realEstateStabilizationEnabled: Boolean,
    cryptoHalvingConfig: CryptoHalvingConfig,
    onEquityMeanReversionChanged: (Boolean) -> Unit,
    onRealEstateStabilizationChanged: (Boolean) -> Unit,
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
            text = "Projection & Valuation Models",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Configure equity realism, real estate ceilings, and crypto halving cycles. Dashboard & Forecast inclusion is configured per asset.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(14.dp))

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
            MeridianSwitch(
                checked = equityMeanReversionEnabled,
                onCheckedChange = onEquityMeanReversionChanged
            )
        }

        HorizontalDivider(
            color = extended.cardBorder.copy(alpha = 0.6f),
            modifier = Modifier.padding(vertical = 10.dp)
        )

        // Real Estate Value Stabilization Ceiling toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Real Estate Value Stabilization",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (realEstateStabilizationEnabled) {
                        "Tapers appreciation toward affordability & aging ceiling (US 2.25x · MX 2.75x)"
                    } else {
                        "Uncapped exponential property appreciation every year"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            MeridianSwitch(
                checked = realEstateStabilizationEnabled,
                onCheckedChange = onRealEstateStabilizationChanged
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
            MeridianSwitch(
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
                MeridianTextField(
                    value = startYearText,
                    onValueChange = {
                        startYearText = it.filter(Char::isDigit).take(4)
                        cycleError = null
                    },
                    label = "Cycle Start Year",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )

                val monthLabel = Month.of(startMonth.coerceIn(1, 12))
                    .getDisplayName(TextStyle.SHORT, Locale.US)
                MeridianOutlinedButton(
                    onClick = {
                        startMonth = if (startMonth >= 12) 1 else startMonth + 1
                    },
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
                MeridianTextField(
                    value = multiplierText,
                    onValueChange = {
                        multiplierText = it
                        cycleError = null
                    },
                    label = "Rally Peak (x)",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                MeridianTextField(
                    value = peakYearsText,
                    onValueChange = {
                        peakYearsText = it
                        cycleError = null
                    },
                    label = "Peak Hold (yrs)",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MeridianTextField(
                    value = drawdownPctText,
                    onValueChange = {
                        drawdownPctText = it
                        cycleError = null
                    },
                    label = "Drawdown (%)",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                MeridianTextField(
                    value = floorYearsText,
                    onValueChange = {
                        floorYearsText = it
                        cycleError = null
                    },
                    label = "Floor Hold (yrs)",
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
                MeridianOutlinedButton(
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
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Reset 4Y Default")
                }
                MeridianPrimaryButton(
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
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Apply Cycle")
                }
            }
        }
    }
}

@Composable
private fun TelemetryRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.45f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TargetAllocationCard(
    enabled: Boolean,
    targets: Map<AssetClass, Double>,
    onEnabledChanged: (Boolean) -> Unit,
    onSaveTargets: (Map<AssetClass, Double>) -> Unit
) {
    val extended = LocalMeridianColors.current
    var draftTexts by remember(targets) {
        mutableStateOf(
            AssetClass.entries.associateWith { ac ->
                val v = targets[ac] ?: 0.0
                if (v % 1.0 == 0.0) String.format(Locale.US, "%.0f", v)
                else String.format(Locale.US, "%.1f", v)
            }
        )
    }
    var targetError by remember { mutableStateOf<String?>(null) }
    val parsedSum = AssetClass.entries.sumOf { ac ->
        (draftTexts[ac]?.trim()?.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    }

    SleekCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Target Allocation & Drift",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Compare actual portfolio weights against your target mix",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            MeridianSwitch(
                checked = enabled,
                onCheckedChange = onEnabledChanged
            )
        }

        AnimatedVisibility(visible = enabled) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Quick portfolio presets
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val presets = listOf(
                        "Growth" to mapOf(
                            AssetClass.STOCK_ETF to 60.0,
                            AssetClass.CRYPTO to 15.0,
                            AssetClass.CASH_HYSA to 5.0,
                            AssetClass.BOND_CUSTOM to 5.0,
                            AssetClass.REAL_ESTATE to 5.0,
                            AssetClass.RETIREMENT_401K to 10.0
                        ),
                        "Balanced" to mapOf(
                            AssetClass.STOCK_ETF to 45.0,
                            AssetClass.CRYPTO to 5.0,
                            AssetClass.CASH_HYSA to 15.0,
                            AssetClass.BOND_CUSTOM to 15.0,
                            AssetClass.REAL_ESTATE to 10.0,
                            AssetClass.RETIREMENT_401K to 10.0
                        ),
                        "Conservative" to mapOf(
                            AssetClass.STOCK_ETF to 30.0,
                            AssetClass.CRYPTO to 0.0,
                            AssetClass.CASH_HYSA to 25.0,
                            AssetClass.BOND_CUSTOM to 25.0,
                            AssetClass.REAL_ESTATE to 10.0,
                            AssetClass.RETIREMENT_401K to 10.0
                        )
                    )
                    presets.forEach { (presetName, presetMap) ->
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    draftTexts = presetMap.mapValues { (_, v) ->
                                        String.format(Locale.US, "%.0f", v)
                                    }
                                    targetError = null
                                },
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, extended.cardBorder)
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = presetName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                AssetClass.entries.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { ac ->
                            MeridianTextField(
                                value = draftTexts[ac] ?: "0",
                                onValueChange = { next ->
                                    draftTexts = draftTexts + (ac to next)
                                    targetError = null
                                },
                                label = "${ac.shortLabel} (%)",
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }

                val isSumValid = kotlin.math.abs(parsedSum - 100.0) <= 0.15
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Total: ${String.format(Locale.US, "%.1f%%", parsedSum)} (must equal 100%)",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (isSumValid) extended.positive else extended.negative
                    )
                    MeridianPrimaryButton(
                        onClick = {
                            if (!isSumValid) {
                                targetError = "Target percentages must total 100% (currently ${String.format(Locale.US, "%.1f%%", parsedSum)})"
                            } else {
                                targetError = null
                                val parsed = AssetClass.entries.associateWith { ac ->
                                    (draftTexts[ac]?.trim()?.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 100.0)
                                }
                                onSaveTargets(parsed)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text("Save Targets")
                    }
                }

                targetError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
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
    targetCurrency: CurrencyCode,
    targetFxRate: Double,
    onTickerQueryChanged: (String, AssetClass) -> Unit,
    onFetchProjection: (String, AssetClass, (AssetLookupResult) -> Unit) -> Unit,
    onLookupRealEstate: (String, PropertyCountry, (RealEstateLookupResult) -> Unit) -> Unit,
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
        mutableStateOf(
            when {
                initialHolding?.isRealEstate == true || initialHolding?.isRetirement401k == true -> "1"
                initialHolding != null -> Formatters.formatQuantity(initialHolding.quantity).replace(",", "")
                else -> ""
            }
        )
    }
    var unitPriceText by remember(initialHolding) {
        mutableStateOf(
            when {
                initialHolding?.isRealEstate == true ->
                    String.format(Locale.US, "%.0f", initialHolding.propertyMarketValueUsd)
                initialHolding?.isRetirement401k == true ->
                    String.format(Locale.US, "%.0f", initialHolding.gross401kBalanceUsd)
                initialHolding != null && initialHolding.lastClosePriceUsd > 0.0 ->
                    String.format(Locale.US, "%.2f", initialHolding.lastClosePriceUsd)
                initialHolding != null && initialHolding.manualUnitPriceUsd > 0.0 ->
                    String.format(Locale.US, "%.2f", initialHolding.manualUnitPriceUsd)
                !assetClass.isMarketTracked && assetClass != AssetClass.REAL_ESTATE && assetClass != AssetClass.RETIREMENT_401K -> "1.00"
                else -> ""
            }
        )
    }
    var averageCostText by remember(initialHolding) {
        mutableStateOf(
            if (initialHolding != null && initialHolding.averageCostUsd > 0.0) {
                String.format(Locale.US, "%.2f", initialHolding.averageCostUsd)
            } else {
                ""
            }
        )
    }
    var buyPriceText by remember(initialHolding) {
        mutableStateOf(
            when {
                initialHolding != null && initialHolding.lastClosePriceUsd > 0.0 ->
                    String.format(Locale.US, "%.2f", initialHolding.lastClosePriceUsd)
                initialHolding != null && initialHolding.manualUnitPriceUsd > 0.0 ->
                    String.format(Locale.US, "%.2f", initialHolding.manualUnitPriceUsd)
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

    // Real Estate fields
    var propertyCountry by remember(initialHolding) {
        mutableStateOf(initialHolding?.propertyCountry ?: PropertyCountry.US)
    }
    var propertyAddress by remember(initialHolding) {
        mutableStateOf(initialHolding?.propertyAddress ?: "")
    }
    var propertyLookupNote by remember(initialHolding) {
        mutableStateOf<String?>(null)
    }
    var isMortgaged by remember(initialHolding) {
        mutableStateOf(initialHolding?.isMortgaged ?: false)
    }
    var mortgageBalanceText by remember(initialHolding) {
        mutableStateOf(
            if (initialHolding?.isMortgaged == true && initialHolding.mortgageBalanceUsd > 0.0) {
                String.format(Locale.US, "%.0f", initialHolding.mortgageBalanceUsd)
            } else {
                ""
            }
        )
    }
    var mortgageMonthlyPaymentText by remember(initialHolding) {
        mutableStateOf(
            if (initialHolding?.isMortgaged == true && initialHolding.mortgageMonthlyPaymentUsd > 0.0) {
                String.format(Locale.US, "%.0f", initialHolding.mortgageMonthlyPaymentUsd)
            } else {
                ""
            }
        )
    }
    var mortgageAprText by remember(initialHolding) {
        mutableStateOf(
            String.format(
                Locale.US,
                "%.2f",
                (initialHolding?.mortgageAnnualInterestRate ?: PropertyCountry.US.defaultMortgageApr) * 100.0
            )
        )
    }

    // 401(k) fields
    var isRoth401k by remember(initialHolding) {
        mutableStateOf(initialHolding?.isRoth401k ?: false)
    }
    var monthly401kContribText by remember(initialHolding) {
        mutableStateOf(
            if (initialHolding?.isRetirement401k == true && initialHolding.monthlyContributionUsd > 0.0) {
                String.format(Locale.US, "%.0f", initialHolding.monthlyContributionUsd)
            } else {
                ""
            }
        )
    }
    var employerMatchText by remember(initialHolding) {
        mutableStateOf(
            if (initialHolding?.isRetirement401k == true && initialHolding.employerMatchMonthlyUsd > 0.0) {
                String.format(Locale.US, "%.0f", initialHolding.employerMatchMonthlyUsd)
            } else {
                ""
            }
        )
    }
    var apply401kPenalty by remember(initialHolding) {
        mutableStateOf(initialHolding?.apply401kEarlyWithdrawalPenalty ?: false)
    }
    var earlyPenaltyPctText by remember(initialHolding) {
        mutableStateOf(
            String.format(
                Locale.US,
                "%.0f",
                (initialHolding?.earlyWithdrawalPenaltyPercent ?: 0.10) * 100.0
            )
        )
    }

    // Per-asset Dashboard & Forecast inclusion settings
    var includeInDashboard by remember(initialHolding) {
        mutableStateOf(initialHolding?.includeInDashboard ?: true)
    }
    var includeInForecast by remember(initialHolding) {
        mutableStateOf(initialHolding?.includeInForecast ?: true)
    }
    var userEditedVisibility by remember(initialHolding) {
        mutableStateOf(initialHolding != null)
    }

    var showDatePicker by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    // Live computed resulting quantity when editing via + Buy / - Sell / Set Total
    val parsedInputQty = quantityText.trim().toDoubleOrNull()
    val resultingQuantity: Double? = when {
        assetClass == AssetClass.REAL_ESTATE || assetClass == AssetClass.RETIREMENT_401K -> 1.0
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
                            validationError = null
                            if (ac != AssetClass.STOCK_ETF) {
                                isVesting = false
                                if (!userEditedVisibility) {
                                    includeInDashboard = true
                                    includeInForecast = true
                                }
                            }
                            if (ac == AssetClass.REAL_ESTATE) {
                                quantityText = "1"
                                if (initialHolding == null) {
                                    ratePercentText = String.format(
                                        Locale.US,
                                        "%.1f",
                                        propertyCountry.defaultAppreciationRate * 100.0
                                    )
                                    rateSource = propertyCountry.appreciationSource
                                    if (unitPriceText == "1.00") unitPriceText = ""
                                }
                            } else if (ac == AssetClass.RETIREMENT_401K) {
                                quantityText = "1"
                                if (initialHolding == null) {
                                    if (symbol.isBlank()) symbol = "401K"
                                    ratePercentText = String.format(Locale.US, "%.1f", ac.defaultAnnualRate * 100.0)
                                    rateSource = "Default 401(k) benchmark"
                                    if (unitPriceText == "1.00") unitPriceText = ""
                                }
                            } else if (initialHolding == null) {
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

        if (assetClass == AssetClass.REAL_ESTATE) {
            // Real Estate Market Country Selector (US vs Mexico)
            Text(
                text = "Property Market",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PropertyCountry.entries.forEach { country ->
                    val selected = propertyCountry == country
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                propertyCountry = country
                                propertyLookupNote = null
                                if (initialHolding == null || !initialHolding.isRealEstate) {
                                    ratePercentText = String.format(
                                        Locale.US,
                                        "%.1f",
                                        country.defaultAppreciationRate * 100.0
                                    )
                                    rateSource = country.appreciationSource
                                    mortgageAprText = String.format(
                                        Locale.US,
                                        "%.2f",
                                        country.defaultMortgageApr * 100.0
                                    )
                                }
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary
                            else LocalMeridianColors.current.cardBorder
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = country.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                            Text(
                                text = "Avg ${String.format(Locale.US, "%.1f%%", country.defaultAppreciationRate * 100.0)}/yr",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Address input + Public Market Valuation Lookup Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MeridianTextField(
                    value = propertyAddress,
                    onValueChange = {
                        propertyAddress = it
                        validationError = null
                    },
                    label = if (propertyCountry == PropertyCountry.US) {
                        "Address or ZIP (e.g. Austin, TX 78701)"
                    } else {
                        "Address in Mexico (e.g. Polanco, CDMX)"
                    },
                    modifier = Modifier.weight(1f)
                )

                MeridianPrimaryButton(
                    onClick = {
                        onLookupRealEstate(propertyAddress, propertyCountry) { res ->
                            propertyLookupNote = res.note
                            if (symbol.isBlank()) symbol = res.suggestedSymbol
                            if (name.isBlank()) name = res.suggestedName
                            if (res.estimatedMarketValueUsd != null && res.estimatedMarketValueUsd > 0.0) {
                                unitPriceText = String.format(Locale.US, "%.0f", res.estimatedMarketValueUsd)
                            }
                            ratePercentText = String.format(
                                Locale.US,
                                "%.1f",
                                res.defaultAnnualAppreciationRate * 100.0
                            )
                            rateSource = res.valuationSource
                        }
                    },
                    enabled = propertyAddress.isNotBlank() && !lookupState.isFetchingProjection,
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
                            contentDescription = "Lookup public property valuation",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            propertyLookupNote?.let { note ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, LocalMeridianColors.current.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Short Label + Property Name
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MeridianTextField(
                    value = symbol,
                    onValueChange = {
                        symbol = it.uppercase(Locale.US)
                        validationError = null
                    },
                    label = "Tag (e.g. HOME)",
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.weight(0.78f)
                )
                MeridianTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = "Property Name",
                    modifier = Modifier.weight(1.22f)
                )
            }

            // Estimated Property Market Valuation (USD)
            val parsedMarketVal = unitPriceText.trim().toDoubleOrNull()
            MeridianTextField(
                value = unitPriceText,
                onValueChange = {
                    unitPriceText = it
                    validationError = null
                },
                label = "Estimated Market Valuation (USD)",
                supportingText = {
                    val helper = if (parsedMarketVal != null && parsedMarketVal > 0.0 && targetCurrency != CurrencyCode.USD) {
                        "≈ ${Formatters.formatCurrency(parsedMarketVal * targetFxRate, targetCurrency, hidden = false)} at live FX"
                    } else {
                        "Enter current estimated property market value in USD"
                    }
                    Text(text = helper, style = MaterialTheme.typography.labelSmall)
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )

            // Ownership & Mortgage Card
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
                        text = "Ownership & Mortgage",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(false to "Fully Owned", true to "Mortgaged").forEach { (mortOption, label) ->
                            val selected = isMortgaged == mortOption
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        isMortgaged = mortOption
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

                    if (!isMortgaged) {
                        Text(
                            text = "100% of property market valuation counts toward Total Assets.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        MeridianTextField(
                            value = mortgageBalanceText,
                            onValueChange = {
                                mortgageBalanceText = it
                                validationError = null
                            },
                            label = "Remaining Mortgage Balance (USD)",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            MeridianTextField(
                                value = mortgageMonthlyPaymentText,
                                onValueChange = {
                                    mortgageMonthlyPaymentText = it
                                    validationError = null
                                },
                                label = "Monthly P&I (USD)",
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1.1f)
                            )
                            MeridianTextField(
                                value = mortgageAprText,
                                onValueChange = {
                                    mortgageAprText = it
                                    validationError = null
                                },
                                label = "APR (%)",
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(0.9f)
                            )
                        }

                        val loanVal = mortgageBalanceText.trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                        val aprVal = (mortgageAprText.trim().toDoubleOrNull() ?: (propertyCountry.defaultMortgageApr * 100.0)) / 100.0
                        val pmtVal = mortgageMonthlyPaymentText.trim().toDoubleOrNull() ?: 0.0
                        val equityPreview = if (parsedMarketVal != null && parsedMarketVal > 0.0) {
                            val netEq = (parsedMarketVal - loanVal).coerceAtLeast(0.0)
                            val estPmtNote = if (pmtVal <= 0.0 && loanVal > 0.0) {
                                val autoPmt = PortfolioCalculator.estimateStandardMonthlyPayment(loanVal, aprVal)
                                " · Auto 30Y est. ${Formatters.formatCurrency(autoPmt, CurrencyCode.USD, hidden = false)}/mo"
                            } else {
                                ""
                            }
                            "Net Property Equity: ${Formatters.formatCurrency(netEq, CurrencyCode.USD, hidden = false)}$estPmtNote"
                        } else {
                            "Property equity = Market Valuation − Remaining Mortgage. Monthly payment amortizes the loan in Forecast."
                        }
                        Text(
                            text = equityPreview,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        } else if (assetClass == AssetClass.RETIREMENT_401K) {
            // 401(k) Tax Treatment Selector (Traditional Pre-Tax vs Roth After-Tax)
            Text(
                text = "Account Type",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(false to "Traditional (Pre-Tax)", true to "Roth (After-Tax)").forEach { (rothOption, label) ->
                    val selected = isRoth401k == rothOption
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                isRoth401k = rothOption
                                validationError = null
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary
                            else LocalMeridianColors.current.cardBorder
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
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

            // Short Tag + Plan / Provider Name
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MeridianTextField(
                    value = symbol,
                    onValueChange = {
                        symbol = it.uppercase(Locale.US)
                        validationError = null
                    },
                    label = "Tag (e.g. 401K)",
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.weight(0.78f)
                )
                MeridianTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = "Plan / Provider Name",
                    modifier = Modifier.weight(1.22f)
                )
            }

            // Current 401(k) Balance (USD)
            val parsed401kBalance = unitPriceText.trim().toDoubleOrNull()
            MeridianTextField(
                value = unitPriceText,
                onValueChange = {
                    unitPriceText = it
                    validationError = null
                },
                label = "Current 401(k) Balance (USD)",
                supportingText = {
                    val helper = if (parsed401kBalance != null && parsed401kBalance > 0.0 && targetCurrency != CurrencyCode.USD) {
                        "≈ ${Formatters.formatCurrency(parsed401kBalance * targetFxRate, targetCurrency, hidden = false)} gross at live FX"
                    } else {
                        "Enter current gross vested 401(k) balance in USD"
                    }
                    Text(text = helper, style = MaterialTheme.typography.labelSmall)
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )

            // Recurring Monthly Contributions & Employer Match Card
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
                        text = "Recurring Monthly Contributions",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MeridianTextField(
                            value = monthly401kContribText,
                            onValueChange = {
                                monthly401kContribText = it
                                validationError = null
                            },
                            label = "Your Contrib. / mo",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f)
                        )
                        MeridianTextField(
                            value = employerMatchText,
                            onValueChange = {
                                employerMatchText = it
                                validationError = null
                            },
                            label = "Employer Match / mo",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    val empMo = monthly401kContribText.trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                    val matchMo = employerMatchText.trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                    val totalMo = empMo + matchMo
                    val contribPreview = if (totalMo > 0.0) {
                        "Adding ${Formatters.formatWholeCurrency(totalMo, CurrencyCode.USD, hidden = false)}/mo (${Formatters.formatWholeCurrency(totalMo * 12.0, CurrencyCode.USD, hidden = false)}/yr: ${Formatters.formatWholeCurrency(empMo * 12.0, CurrencyCode.USD, hidden = false)} you + ${Formatters.formatWholeCurrency(matchMo * 12.0, CurrencyCode.USD, hidden = false)} match) in Forecast"
                    } else {
                        "Optional: add your monthly payroll contribution and employer match for Forecast compounding"
                    }
                    Text(
                        text = contribPreview,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (totalMo > 0.0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Early Withdrawal Penalty Card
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Early Withdrawal Penalty",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Deduct penalty if withdrawing before retirement age",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        MeridianSwitch(
                            checked = apply401kPenalty,
                            onCheckedChange = {
                                apply401kPenalty = it
                                validationError = null
                            }
                        )
                    }
                    if (apply401kPenalty) {
                        MeridianTextField(
                            value = earlyPenaltyPctText,
                            onValueChange = {
                                earlyPenaltyPctText = it
                                validationError = null
                            },
                            label = "Penalty Percentage (%)",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                        val penPctVal = (earlyPenaltyPctText.trim().toDoubleOrNull() ?: 10.0).coerceIn(0.0, 90.0)
                        val previewText = if (parsed401kBalance != null && parsed401kBalance > 0.0) {
                            val penAmt = parsed401kBalance * (penPctVal / 100.0)
                            val netAmt = (parsed401kBalance - penAmt).coerceAtLeast(0.0)
                            "Gross ${Formatters.formatWholeCurrency(parsed401kBalance, CurrencyCode.USD, hidden = false)} − ${penPctVal.toInt()}% (${Formatters.formatWholeCurrency(penAmt, CurrencyCode.USD, hidden = false)}) → ${Formatters.formatWholeCurrency(netAmt, CurrencyCode.USD, hidden = false)} net counted in Total Assets & Forecast"
                        } else {
                            "Default 10% early withdrawal penalty (or include estimated tax withholding). Counted balance = gross minus penalty %."
                        }
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        } else {
            // Ticker / Label + Live Web Projection Query Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MeridianTextField(
                    value = symbol,
                    onValueChange = { input ->
                        symbol = input.uppercase(Locale.US)
                        validationError = null
                        onTickerQueryChanged(input, assetClass)
                    },
                    label = when (assetClass) {
                        AssetClass.STOCK_ETF -> "Ticker (e.g. VOO, AAPL)"
                        AssetClass.CRYPTO -> "Coin (e.g. BTC-USD, ETH)"
                        AssetClass.CASH_HYSA -> "Label (e.g. HYSA)"
                        AssetClass.BOND_CUSTOM -> "Label (e.g. TBILL)"
                        AssetClass.REAL_ESTATE -> "Tag (e.g. HOME)"
                        AssetClass.RETIREMENT_401K -> "Tag (e.g. 401K)"
                    },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.weight(1f)
                )

                if (assetClass.isMarketTracked) {
                    MeridianPrimaryButton(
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

            MeridianTextField(
                value = name,
                onValueChange = { name = it },
                label = "Display Name",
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
                MeridianTextField(
                    value = quantityText,
                    onValueChange = {
                        quantityText = it
                        validationError = null
                    },
                    label = qtyLabel,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )

                MeridianTextField(
                    value = unitPriceText,
                    onValueChange = { unitPriceText = it },
                    label = "Unit Price (USD)",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }

            if (initialHolding != null && quantityEditMode == QuantityEditMode.BUY_ADD) {
                MeridianTextField(
                    value = buyPriceText,
                    onValueChange = { buyPriceText = it },
                    label = "Buy Price per Unit (USD, optional)",
                    supportingText = {
                        val buyQty = parsedInputQty?.takeIf { it > 0.0 }
                        val buyPx = buyPriceText.trim().toDoubleOrNull()
                            ?: unitPriceText.trim().toDoubleOrNull()
                            ?: initialHolding.lastClosePriceUsd
                        if (buyQty != null && buyPx > 0.0) {
                            val newAvg = PortfolioCalculator.computeWeightedAverageCost(
                                oldQuantity = initialHolding.quantity,
                                oldAverageCostUsd = initialHolding.averageCostUsd,
                                buyQuantity = buyQty,
                                buyPriceUsd = buyPx
                            )
                            Text(
                                text = "New weighted avg cost: \$${String.format(Locale.US, "%.2f", newAvg)} / unit",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                            )
                        } else {
                            Text(
                                text = "Automatically updates your weighted average cost basis",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                MeridianTextField(
                    value = averageCostText,
                    onValueChange = { averageCostText = it },
                    label = "Avg Cost Basis per Unit (USD, optional)",
                    supportingText = {
                        Text(
                            text = "Enables Unrealized P&L & Total Return on Dashboard",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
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
                                        if (!userEditedVisibility) {
                                            includeInDashboard = !vestOption
                                            includeInForecast = true
                                        }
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
                            MeridianOutlinedButton(
                                onClick = { showDatePicker = true },
                                modifier = Modifier
                                    .weight(1.15f)
                                    .height(54.dp)
                            ) {
                                val dateStr = LocalDate.ofEpochDay(vestingEpochDay).format(profileVestDateFmt)
                                Text("Vest: $dateStr")
                            }

                            MeridianTextField(
                                value = taxWithholdingText,
                                onValueChange = {
                                    taxWithholdingText = it
                                    validationError = null
                                },
                                label = "Tax (%)",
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

        MeridianTextField(
            value = ratePercentText,
            onValueChange = {
                ratePercentText = it
                rateSource = "Custom user rate"
            },
            label = when (assetClass) {
                AssetClass.REAL_ESTATE -> "Avg Annual Appreciation Rate (%)"
                AssetClass.RETIREMENT_401K -> "Expected Annual Return (%)"
                else -> "Avg Projected Annual Rate (%)"
            },
            supportingText = {
                Text(
                    text = lookupState.error ?: "Source: $rateSource",
                    style = MaterialTheme.typography.labelSmall
                )
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
        )

        // Per-asset Dashboard & Forecast Visibility Controls
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            border = BorderStroke(1.dp, LocalMeridianColors.current.cardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Visibility & Calculations",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Include in Dashboard",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Count in Total Assets, charts & breakdown",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    MeridianSwitch(
                        checked = includeInDashboard,
                        onCheckedChange = {
                            includeInDashboard = it
                            userEditedVisibility = true
                        }
                    )
                }
                HorizontalDivider(color = LocalMeridianColors.current.cardBorder.copy(alpha = 0.55f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Include in Forecast",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Count in future projection curves & totals",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    MeridianSwitch(
                        checked = includeInForecast,
                        onCheckedChange = {
                            includeInForecast = it
                            userEditedVisibility = true
                        }
                    )
                }
            }
        }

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
            MeridianOutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f)
            ) {
                Text("Cancel")
            }
            MeridianPrimaryButton(
                onClick = {
                    val isRe = assetClass == AssetClass.REAL_ESTATE
                    val is401k = assetClass == AssetClass.RETIREMENT_401K
                    val isBalanceAsset = isRe || is401k
                    val rawCleanSymbol = symbol.trim().uppercase(Locale.US)
                    val cleanSymbol = when {
                        isRe && rawCleanSymbol.isBlank() ->
                            if (propertyCountry == PropertyCountry.MX) "MX-HOME" else "RE-HOME"
                        is401k && rawCleanSymbol.isBlank() ->
                            if (isRoth401k) "ROTH-401K" else "401K"
                        else -> rawCleanSymbol
                    }
                    val inputQty = if (isBalanceAsset) 1.0 else quantityText.trim().toDoubleOrNull()
                    val finalQty = if (isBalanceAsset) 1.0 else resultingQuantity
                    val ratePct = ratePercentText.trim().toDoubleOrNull()
                    val unitPrice = unitPriceText.trim().toDoubleOrNull()
                        ?: if (!assetClass.isMarketTracked && !isBalanceAsset) 1.0 else 0.0
                    val taxPct = taxWithholdingText.trim().toDoubleOrNull()
                    val mortgageBal = if (isRe && isMortgaged) {
                        mortgageBalanceText.trim().toDoubleOrNull()
                    } else {
                        0.0
                    }
                    val mortgagePmt = if (isRe && isMortgaged && mortgageMonthlyPaymentText.isNotBlank()) {
                        mortgageMonthlyPaymentText.trim().toDoubleOrNull()
                    } else {
                        0.0
                    }
                    val mortgageAprPct = if (isRe && isMortgaged) {
                        mortgageAprText.trim().toDoubleOrNull()
                    } else {
                        propertyCountry.defaultMortgageApr * 100.0
                    }
                    val emp401kMo = if (is401k && monthly401kContribText.isNotBlank()) {
                        monthly401kContribText.trim().toDoubleOrNull()
                    } else {
                        0.0
                    }
                    val match401kMo = if (is401k && employerMatchText.isNotBlank()) {
                        employerMatchText.trim().toDoubleOrNull()
                    } else {
                        0.0
                    }
                    val earlyPenPct = if (is401k && apply401kPenalty) {
                        earlyPenaltyPctText.trim().toDoubleOrNull()
                    } else {
                        10.0
                    }

                    when {
                        cleanSymbol.isBlank() -> validationError = "Enter a ticker or asset label"
                        isRe && unitPrice <= 0.0 ->
                            validationError = "Enter an estimated property market valuation (USD)"
                        is401k && (unitPrice < 0.0 || (unitPrice == 0.0 && (emp401kMo ?: 0.0) <= 0.0 && (match401kMo ?: 0.0) <= 0.0)) ->
                            validationError = "Enter a current 401(k) balance or monthly contribution (USD)"
                        is401k && (emp401kMo == null || emp401kMo < 0.0) ->
                            validationError = "Enter a valid monthly employee contribution (USD)"
                        is401k && (match401kMo == null || match401kMo < 0.0) ->
                            validationError = "Enter a valid monthly employer match (USD)"
                        is401k && apply401kPenalty && (earlyPenPct == null || earlyPenPct < 0.0 || earlyPenPct > 90.0) ->
                            validationError = "Enter an early withdrawal penalty between 0% and 90%"
                        !isBalanceAsset && (inputQty == null || inputQty <= 0.0) ->
                            validationError = "Enter a valid positive quantity"
                        !isBalanceAsset && (finalQty == null || finalQty <= 0.0) ->
                            validationError = "Resulting quantity must be greater than zero"
                        ratePct == null -> validationError = "Enter a valid annual rate percentage"
                        assetClass == AssetClass.STOCK_ETF && isVesting && (taxPct == null || taxPct < 0.0 || taxPct > 90.0) ->
                            validationError = "Enter tax withholding between 0% and 90%"
                        isRe && isMortgaged && (mortgageBal == null || mortgageBal < 0.0) ->
                            validationError = "Enter a valid remaining mortgage balance (USD)"
                        isRe && isMortgaged && (mortgagePmt == null || mortgagePmt < 0.0) ->
                            validationError = "Enter a valid monthly payment (or leave blank for 30Y estimate)"
                        isRe && isMortgaged && (mortgageAprPct == null || mortgageAprPct < 0.0 || mortgageAprPct > 35.0) ->
                            validationError = "Enter a mortgage interest rate between 0% and 35%"
                        else -> {
                            val normalizedSymbol = if (assetClass == AssetClass.CRYPTO && !cleanSymbol.contains("-")) {
                                "$cleanSymbol-USD"
                            } else {
                                cleanSymbol
                            }
                            val equityVesting = assetClass == AssetClass.STOCK_ETF && isVesting
                            val fallbackName = when {
                                isRe -> propertyAddress.trim().take(36).ifBlank { "${propertyCountry.displayName} Property" }
                                is401k -> if (isRoth401k) "Roth 401(k) Plan" else "Traditional 401(k) Plan"
                                else -> normalizedSymbol
                            }
                            val finalAverageCostUsd = when {
                                isBalanceAsset -> averageCostText.trim().toDoubleOrNull()?.coerceAtLeast(0.0)
                                    ?: (initialHolding?.averageCostUsd ?: 0.0)
                                initialHolding != null && quantityEditMode == QuantityEditMode.BUY_ADD -> {
                                    val buyQty = (inputQty ?: 0.0).coerceAtLeast(0.0)
                                    val buyPx = buyPriceText.trim().toDoubleOrNull()
                                        ?: unitPrice.takeIf { it > 0.0 }
                                        ?: initialHolding.lastClosePriceUsd
                                    if (buyQty > 0.0 && buyPx > 0.0) {
                                        PortfolioCalculator.computeWeightedAverageCost(
                                            oldQuantity = initialHolding.quantity,
                                            oldAverageCostUsd = initialHolding.averageCostUsd,
                                            buyQuantity = buyQty,
                                            buyPriceUsd = buyPx
                                        )
                                    } else {
                                        initialHolding.averageCostUsd
                                    }
                                }
                                else -> averageCostText.trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                            }
                            onSave(
                                AssetHolding(
                                    id = initialHolding?.id ?: 0L,
                                    symbol = normalizedSymbol,
                                    name = name.trim().ifBlank { fallbackName },
                                    assetClass = assetClass,
                                    quantity = finalQty ?: 1.0,
                                    projectedAnnualRate = (ratePct / 100.0).coerceIn(-0.50, 1.0),
                                    rateSource = rateSource,
                                    manualUnitPriceUsd = unitPrice,
                                    lastClosePriceUsd = if (unitPrice > 0.0) unitPrice else (initialHolding?.lastClosePriceUsd ?: 0.0),
                                    lastCloseEpochDay = initialHolding?.lastCloseEpochDay ?: 0L,
                                    createdAtEpochMs = initialHolding?.createdAtEpochMs ?: System.currentTimeMillis(),
                                    isVesting = equityVesting,
                                    vestingEpochDay = if (equityVesting) vestingEpochDay else null,
                                    taxWithholdingPercent = if (equityVesting) ((taxPct ?: 35.0) / 100.0) else 0.35,
                                    propertyCountry = propertyCountry,
                                    propertyAddress = if (isRe) propertyAddress.trim() else "",
                                    isMortgaged = isRe && isMortgaged,
                                    mortgageBalanceUsd = if (isRe && isMortgaged) (mortgageBal ?: 0.0) else 0.0,
                                    mortgageMonthlyPaymentUsd = if (isRe && isMortgaged) (mortgagePmt ?: 0.0) else 0.0,
                                    mortgageAnnualInterestRate = if (isRe && isMortgaged) {
                                        ((mortgageAprPct ?: (propertyCountry.defaultMortgageApr * 100.0)) / 100.0)
                                    } else {
                                        propertyCountry.defaultMortgageApr
                                    },
                                    includeInDashboard = includeInDashboard,
                                    includeInForecast = includeInForecast,
                                    monthlyContributionUsd = if (is401k) (emp401kMo ?: 0.0) else 0.0,
                                    employerMatchMonthlyUsd = if (is401k) (match401kMo ?: 0.0) else 0.0,
                                    isRoth401k = is401k && isRoth401k,
                                    apply401kEarlyWithdrawalPenalty = is401k && apply401kPenalty,
                                    earlyWithdrawalPenaltyPercent = if (is401k && apply401kPenalty) {
                                        ((earlyPenPct ?: 10.0) / 100.0).coerceIn(0.0, 0.90)
                                    } else {
                                        0.10
                                    },
                                    averageCostUsd = finalAverageCostUsd
                                )
                            )
                        }
                    }
                },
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

@Composable
private fun NotificationsCard(
    notifications: NotificationPreferences,
    targetCurrency: CurrencyCode,
    liveTargetRateFromUsd: Double,
    targetAllocationEnabled: Boolean,
    isVaultEncrypted: Boolean,
    onUpdate: (NotificationPreferences) -> Unit,
    onSendTest: () -> Unit,
    onShowNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val extended = LocalMeridianColors.current
    var pendingActionAfterPermission by remember { mutableStateOf<String?>(null) }

    val fxAboveInit = if (notifications.fxAlertAboveRate > 0.0) {
        String.format(Locale.US, if (targetCurrency.fractionDigits == 0) "%.2f" else "%.4f", notifications.fxAlertAboveRate)
    } else ""
    val fxBelowInit = if (notifications.fxAlertBelowRate > 0.0) {
        String.format(Locale.US, if (targetCurrency.fractionDigits == 0) "%.2f" else "%.4f", notifications.fxAlertBelowRate)
    } else ""

    var fxAboveText by remember(notifications.fxAlertAboveRate, targetCurrency) { mutableStateOf(fxAboveInit) }
    var fxBelowText by remember(notifications.fxAlertBelowRate, targetCurrency) { mutableStateOf(fxBelowInit) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingActionAfterPermission
        pendingActionAfterPermission = null
        if (granted) {
            when (action) {
                "ENABLE" -> {
                    onUpdate(notifications.copy(enabled = true))
                    onShowNotice("On-device notifications enabled")
                }
                "TEST" -> onSendTest()
            }
        } else {
            onShowNotice("Notification permission denied — enable it in Android Settings")
        }
    }

    fun hasPostPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun requestOrRun(action: String, onGranted: () -> Unit) {
        if (hasPostPermission()) {
            onGranted()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pendingActionAfterPermission = action
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onGranted()
        }
    }

    SleekCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Notifications & Alerts",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "100% on-device WorkManager alerts · zero cloud push",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            MeridianSwitch(
                checked = notifications.enabled,
                onCheckedChange = { wantEnabled ->
                    if (wantEnabled) {
                        requestOrRun("ENABLE") {
                            onUpdate(notifications.copy(enabled = true))
                        }
                    } else {
                        onUpdate(notifications.copy(enabled = false))
                    }
                }
            )
        }

        AnimatedVisibility(visible = notifications.enabled) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.6f),
                    modifier = Modifier.padding(vertical = 12.dp)
                )

                // 1. Daily EOD Market Summary
                NotificationToggleRow(
                    title = "Daily EOD Market Summary",
                    subtitle = "Weekdays after 4:15 PM ET market close",
                    checked = notifications.eodSummaryEnabled,
                    onCheckedChange = { onUpdate(notifications.copy(eodSummaryEnabled = it)) }
                )
                AnimatedVisibility(visible = notifications.eodSummaryEnabled) {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        Text(
                            text = "Only notify if daily portfolio move is at least",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                0.0 to "Always",
                                0.5 to "≥0.5%",
                                1.0 to "≥1%",
                                2.0 to "≥2%"
                            ).forEach { (pct, label) ->
                                NotificationOptionPill(
                                    label = label,
                                    selected = kotlin.math.abs(notifications.eodMinMovePercent - pct) < 0.01,
                                    onClick = { onUpdate(notifications.copy(eodMinMovePercent = pct)) }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.5f),
                    modifier = Modifier.padding(vertical = 12.dp)
                )

                // 2. Significant Trend & Volatility Alerts
                NotificationToggleRow(
                    title = "Trend & Volatility Alerts",
                    subtitle = "Single-asset swings & 3-day pullback/rally streaks",
                    checked = notifications.trendAlertsEnabled,
                    onCheckedChange = { onUpdate(notifications.copy(trendAlertsEnabled = it)) }
                )
                AnimatedVisibility(visible = notifications.trendAlertsEnabled) {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        Text(
                            text = "Single-asset daily swing threshold",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(3.0, 5.0, 8.0, 10.0).forEach { pct ->
                                NotificationOptionPill(
                                    label = "±${pct.toInt()}%",
                                    selected = kotlin.math.abs(notifications.singleAssetMoveThresholdPercent - pct) < 0.01,
                                    onClick = {
                                        onUpdate(notifications.copy(singleAssetMoveThresholdPercent = pct))
                                    }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.5f),
                    modifier = Modifier.padding(vertical = 12.dp)
                )

                // 3. Equity Vesting Reminders
                NotificationToggleRow(
                    title = "Equity Vesting Reminders",
                    subtitle = "7-day vesting heads-up & vest-day net share auto-merge",
                    checked = notifications.vestingRemindersEnabled,
                    onCheckedChange = { onUpdate(notifications.copy(vestingRemindersEnabled = it)) }
                )

                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.5f),
                    modifier = Modifier.padding(vertical = 12.dp)
                )

                // 4a. Target Allocation Drift Alerts
                NotificationToggleRow(
                    title = "Rebalance Drift Alerts",
                    subtitle = if (targetAllocationEnabled) {
                        "Alert at EOD when any asset class drifts ≥${notifications.rebalanceDriftThresholdPercent.toInt()}% from target"
                    } else {
                        "Enable Target Allocation above to activate drift alerts"
                    },
                    checked = notifications.rebalanceDriftEnabled,
                    onCheckedChange = { onUpdate(notifications.copy(rebalanceDriftEnabled = it)) }
                )

                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.5f),
                    modifier = Modifier.padding(vertical = 12.dp)
                )

                // 4b. FX Rate Target Alerts
                val spotRateLabel = String.format(
                    Locale.US,
                    if (targetCurrency.fractionDigits == 0) "%.2f" else "%.4f",
                    liveTargetRateFromUsd
                )
                NotificationToggleRow(
                    title = "FX Rate Alerts (USD → ${targetCurrency.code})",
                    subtitle = "Live spot: 1 USD = $spotRateLabel ${targetCurrency.code}",
                    checked = notifications.fxAlertEnabled,
                    onCheckedChange = { onUpdate(notifications.copy(fxAlertEnabled = it)) }
                )
                AnimatedVisibility(visible = notifications.fxAlertEnabled) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MeridianTextField(
                                value = fxAboveText,
                                onValueChange = { fxAboveText = it },
                                label = "Notify Above",
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                            MeridianTextField(
                                value = fxBelowText,
                                onValueChange = { fxBelowText = it },
                                label = "Notify Below",
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        MeridianOutlinedButton(
                            onClick = {
                                val above = fxAboveText.trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                                val below = fxBelowText.trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                                onUpdate(
                                    notifications.copy(
                                        fxAlertAboveRate = above,
                                        fxAlertBelowRate = below
                                    )
                                )
                                onShowNotice("FX alert targets saved")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Save FX Alert Targets")
                        }
                    }
                }

                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.5f),
                    modifier = Modifier.padding(vertical = 12.dp)
                )

                // Quiet Hours
                NotificationToggleRow(
                    title = "Quiet Hours (10 PM – 7 AM)",
                    subtitle = "Suppress background alerts overnight",
                    checked = notifications.quietHoursEnabled,
                    onCheckedChange = { onUpdate(notifications.copy(quietHoursEnabled = it)) }
                )

                HorizontalDivider(
                    color = extended.cardBorder.copy(alpha = 0.5f),
                    modifier = Modifier.padding(vertical = 12.dp)
                )

                // Option A Vault Privacy Control
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    border = BorderStroke(1.dp, extended.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "Vault Privacy (Option A)",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (isVaultEncrypted) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        }
                                    ) {
                                        Text(
                                            text = if (isVaultEncrypted) "Vault Locked-Safe" else "Ready",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isVaultEncrypted) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = "Public ticker alerts while SQLCipher is locked (tickers only — zero quantities, balances, or cost basis). Lock-screen text is always redacted.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            MeridianSwitch(
                                checked = notifications.vaultPublicTickerAlertsEnabled,
                                onCheckedChange = {
                                    onUpdate(notifications.copy(vaultPublicTickerAlertsEnabled = it))
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                MeridianOutlinedButton(
                    onClick = {
                        requestOrRun("TEST") {
                            onSendTest()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Send Test Notification")
                }
            }
        }
    }
}

@Composable
private fun NotificationToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        MeridianSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun NotificationOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val extended = LocalMeridianColors.current
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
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
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

