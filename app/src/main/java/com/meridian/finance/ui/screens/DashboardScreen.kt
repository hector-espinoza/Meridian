package com.meridian.finance.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.verticalScroll
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.AssetValuation
import com.meridian.finance.domain.model.ChartPoint
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.TimeRange
import com.meridian.finance.ui.AssetDetailUiState
import com.meridian.finance.ui.MeridianUiState
import com.meridian.finance.ui.components.AllocationSegmentedBar
import com.meridian.finance.ui.components.AnimatedHeroBalance
import com.meridian.finance.ui.components.CurrencyConversionBar
import com.meridian.finance.ui.components.MeridianLineChart
import com.meridian.finance.ui.components.MeridianOutlinedButton
import com.meridian.finance.ui.components.MeridianPrimaryButton
import com.meridian.finance.ui.components.MeridianScreenHeader
import com.meridian.finance.ui.components.MeridianTonalButton
import com.meridian.finance.ui.components.MetricTile
import com.meridian.finance.ui.components.PillSelectorRow
import com.meridian.finance.ui.components.PulsingStatusDot
import com.meridian.finance.ui.components.SleekCard
import com.meridian.finance.ui.theme.LocalMeridianColors
import com.meridian.finance.ui.util.Formatters
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val vestDateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    uiState: MeridianUiState,
    assetDetailState: AssetDetailUiState?,
    isVaultEncrypted: Boolean,
    onLockVaultNow: () -> Unit,
    onSelectTimeRange: (TimeRange) -> Unit,
    onSelectClassFilter: (AssetClass?) -> Unit,
    onToggleBenchmarkOverlay: () -> Unit,
    onToggleConvertCurrency: (Boolean) -> Unit,
    onToggleHideBalances: () -> Unit,
    onRefreshLive: () -> Unit,
    onLoadSample: () -> Unit,
    onDismissSample: () -> Unit,
    onNavigateToProfileAdd: () -> Unit,
    onOpenAssetDetail: (Long) -> Unit,
    onCloseAssetDetail: () -> Unit,
    onSelectDetailTimeRange: (TimeRange) -> Unit,
    onEditHolding: (AssetHolding) -> Unit,
    modifier: Modifier = Modifier
) {
    val extended = LocalMeridianColors.current
    val prefs = uiState.preferences
    val currency = uiState.activeCurrency
    val hidden = prefs.hideBalances
    var scrubbedPoint by remember(uiState.selectedRange) { mutableStateOf<ChartPoint?>(null) }

    val startValue = uiState.chartSeries.firstOrNull()?.value ?: uiState.portfolioStats.totalValueDisplay
    val displayAmount = scrubbedPoint?.value ?: uiState.portfolioStats.totalValueDisplay
    val deltaAmount = if (scrubbedPoint != null) {
        displayAmount - startValue
    } else {
        uiState.portfolioStats.periodChangeDisplay
    }
    val deltaPercent = if (scrubbedPoint != null && startValue > 0.0) {
        (deltaAmount / startValue) * 100.0
    } else {
        uiState.portfolioStats.periodChangePercent
    }
    val isPositive = deltaAmount >= -0.004
    val trendColor = if (isPositive) extended.positive else extended.negative

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Minimal top header (matches ForecastScreen height & actions)
        item {
            MeridianScreenHeader(
                title = "Meridian",
                subtitle = if (uiState.selectedRange.isEphemeralLive) {
                    "Live quote · Ephemeral in-memory"
                } else {
                    (if (isVaultEncrypted) "Encrypted SQLCipher vault" else "Daily close database") +
                        " · ${currency.code}"
                },
                actions = {
                    if (isVaultEncrypted) {
                        IconButton(onClick = onLockVaultNow) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = "Lock encrypted vault",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    IconButton(onClick = onToggleHideBalances) {
                        Icon(
                            imageVector = if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = "Toggle balance visibility",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (uiState.isRefreshingLive) {
                        Box(
                            modifier = Modifier.size(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        IconButton(onClick = onRefreshLive) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Refresh live quotes",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )
        }

        // Live USD -> Target Currency conversion switch & live FX rate
        item {
            CurrencyConversionBar(
                targetCurrency = prefs.targetCurrency,
                convertEnabled = prefs.convertToTargetCurrency,
                targetRateFromUsd = uiState.targetCurrencyRateFromUsd,
                fxLiveLoaded = uiState.fxLiveLoaded,
                fxSource = uiState.fxSource,
                onToggleConvert = onToggleConvertCurrency
            )
        }

        // First-launch optional sample portfolio banner (only emitted when visible so spacing matches Forecast)
        if (uiState.holdings.isEmpty() && !prefs.sampleBannerDismissed) {
            item {
                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    SleekCard {
                        Text(
                            text = "Start with a clean slate or explore sample data",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Load a balanced sample portfolio (ETFs, stocks, crypto, cash, and treasuries) to preview historical charts and future forecasts. You can clear it anytime in Profile.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MeridianPrimaryButton(
                                onClick = onLoadSample,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Load Sample")
                            }
                            MeridianOutlinedButton(
                                onClick = {
                                    onDismissSample()
                                    onNavigateToProfileAdd()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Add Asset")
                            }
                        }
                    }
                }
            }
        }

        // Hero Net Worth + Interactive Chart Card (identical sizing & rhythm to ForecastScreen)
        item {
            val seriesMin = remember(uiState.chartSeries) { uiState.chartSeries.minOfOrNull { it.value } }
            val seriesMax = remember(uiState.chartSeries) { uiState.chartSeries.maxOfOrNull { it.value } }
            SleekCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = scrubbedPoint?.label ?: "Total Assets",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (uiState.selectedRange == TimeRange.LIVE) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(extended.positive.copy(alpha = 0.14f))
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            PulsingStatusDot(color = extended.positive, modifier = Modifier.size(6.dp))
                            Text(
                                text = "LIVE",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = extended.positive
                            )
                        }
                    } else {
                        Text(
                            text = uiState.selectedRange.label,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = trendColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(trendColor.copy(alpha = 0.14f))
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                AnimatedHeroBalance(
                    amount = displayAmount,
                    currency = currency,
                    hidden = hidden
                )

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val deltaText = "${
                        Formatters.formatCurrency(deltaAmount, currency, hidden = hidden, signed = true)
                    } (${Formatters.formatPercent(deltaPercent)})"

                    Text(
                        text = deltaText,
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = trendColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = scrubbedPoint?.let { "since start" } ?: uiState.selectedRange.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (seriesMin != null && seriesMax != null && uiState.chartSeries.size >= 2) {
                            "Range: ${
                                Formatters.formatCompactCurrency(seriesMin, currency, hidden)
                            } – ${
                                Formatters.formatCompactCurrency(seriesMax, currency, hidden)
                            }"
                        } else {
                            "Period: ${uiState.selectedRange.label} · ${currency.code}"
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    if (!uiState.selectedRange.isEphemeralLive && uiState.holdings.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        val benchActive = uiState.showBenchmarkOverlay
                        val benchPct = uiState.portfolioStats.benchmarkReturnPercent
                        val chipText = if (benchActive && benchPct != null) {
                            "S&P 500 ${Formatters.formatPercent(benchPct)}"
                        } else {
                            "vs S&P 500"
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (benchActive) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                )
                                .clickable(onClick = onToggleBenchmarkOverlay)
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = chipText,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = if (benchActive) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (benchActive) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                MeridianLineChart(
                    points = uiState.chartSeries,
                    lineColor = if (uiState.holdings.isEmpty()) MaterialTheme.colorScheme.primary else trendColor,
                    height = 208.dp,
                    showConfidenceBand = false,
                    showLivePulse = uiState.selectedRange == TimeRange.LIVE,
                    showBaseline = true,
                    benchmarkPoints = uiState.benchmarkSeries,
                    animationKey = "${uiState.selectedRange.name}_${uiState.showBenchmarkOverlay}",
                    onScrubPointChanged = { scrubbedPoint = it }
                )

                Spacer(modifier = Modifier.height(12.dp))

                PillSelectorRow(
                    items = TimeRange.entries,
                    selected = uiState.selectedRange,
                    labelOf = { it.label },
                    onSelected = onSelectTimeRange,
                    highlightDotPredicate = { it == TimeRange.LIVE }
                )
            }
        }

        // Portfolio Statistics Bento Grid (aligned Today's Change, Unrealized P&L, Top Mover & Laggard)
        item {
            val stats = uiState.portfolioStats
            val dailyColor = if (stats.dailyChangeDisplay >= -0.004) extended.positive else extended.negative
            val rangeLabel = uiState.selectedRange.label
            val mover = stats.topMover
            val laggard = stats.laggard
            val moverPct = mover?.periodChangePercent ?: 0.0
            val laggardPct = laggard?.periodChangePercent ?: 0.0
            val pnlPct = stats.totalUnrealizedGainPercent
            val pnlColor = if (stats.totalUnrealizedGainDisplay >= -0.004) extended.positive else extended.negative

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = "Today's Change",
                        value = Formatters.formatCurrency(
                            stats.dailyChangeDisplay,
                            currency,
                            hidden = hidden,
                            signed = true
                        ),
                        subtext = Formatters.formatPercent(stats.dailyChangePercent),
                        subtextColor = dailyColor,
                        modifier = Modifier.weight(1f)
                    )
                    if (pnlPct != null) {
                        MetricTile(
                            label = "Unrealized P&L",
                            value = Formatters.formatCurrency(
                                stats.totalUnrealizedGainDisplay,
                                currency,
                                hidden = hidden,
                                signed = true
                            ),
                            subtext = Formatters.formatPercent(pnlPct),
                            subtextColor = pnlColor,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        MetricTile(
                            label = "Unrealized P&L",
                            value = "—",
                            subtext = "Set avg cost in Profile",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = "Top Mover ($rangeLabel)",
                        value = mover?.holding?.symbol ?: "—",
                        subtext = mover?.let { Formatters.formatPercent(it.periodChangePercent) } ?: "No holdings",
                        subtextColor = if (moverPct >= -0.004) extended.positive else extended.negative,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Laggard ($rangeLabel)",
                        value = laggard?.holding?.symbol ?: "—",
                        subtext = laggard?.let { Formatters.formatPercent(it.periodChangePercent) } ?: "No holdings",
                        subtextColor = if (laggardPct >= -0.004) extended.positive else extended.negative,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = "Weighted Avg CAGR",
                        value = Formatters.formatAnnualRate(stats.weightedExpectedCagr),
                        subtext = "Projected / yr",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Tracked Assets",
                        value = "${stats.holdingCount}",
                        subtext = if (prefs.lastEodSyncMarketDate.isNotBlank()) {
                            "EOD ${prefs.lastEodSyncMarketDate}"
                        } else {
                            "Daily close sync"
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Allocation Breakdown Bar (with optional Target Allocation & Rebalance Drift)
        if (uiState.portfolioStats.allocations.isNotEmpty()) {
            item {
                SleekCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Asset Allocation",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (prefs.targetAllocationEnabled) {
                            Text(
                                text = "Actual / Target · Drift",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    AllocationSegmentedBar(
                        allocations = uiState.portfolioStats.allocations,
                        currency = currency,
                        hideBalances = hidden
                    )
                }
            }
        }

        // Cash Flow & Upcoming Vesting Timeline Card
        val annualPassive = uiState.portfolioStats.estimatedAnnualPassiveIncomeDisplay
        val upcomingVests = uiState.portfolioStats.upcomingVests
        if (annualPassive > 0.0 || upcomingVests.isNotEmpty()) {
            item {
                SleekCard {
                    Text(
                        text = "Cash Flow & Vesting",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    if (annualPassive > 0.0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Est. Passive Yield (Cash & Fixed)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "~${
                                        Formatters.formatCurrency(annualPassive / 12.0, currency, hidden)
                                    } / mo average",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "${Formatters.formatCurrency(annualPassive, currency, hidden)}/yr",
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                color = extended.positive
                            )
                        }
                    }

                    if (annualPassive > 0.0 && upcomingVests.isNotEmpty()) {
                        HorizontalDivider(
                            color = extended.cardBorder.copy(alpha = 0.6f),
                            modifier = Modifier.padding(vertical = 10.dp)
                        )
                    }

                    if (upcomingVests.isNotEmpty()) {
                        Text(
                            text = "UPCOMING EQUITY VESTING",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        upcomingVests.take(4).forEachIndexed { idx, vest ->
                            val vestDate = LocalDate.ofEpochDay(vest.vestingEpochDay).format(vestDateFmt)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${vest.symbol} · $vestDate",
                                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${Formatters.formatQuantity(vest.netShares)} net shares (${(vest.taxWithholdingPercent * 100).toInt()}% tax)",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = Formatters.formatCurrency(vest.estimatedValueDisplay, currency, hidden),
                                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (idx < minOf(upcomingVests.size, 4) - 1) {
                                HorizontalDivider(color = extended.cardBorder.copy(alpha = 0.45f))
                            }
                        }
                    }
                }
            }
        }

        // Asset Breakdown Table
        item {
            SleekCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Holdings Breakdown",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Tap for details",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Optional class filter row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChipText(
                        label = "All",
                        selected = uiState.selectedClassFilter == null,
                        onClick = { onSelectClassFilter(null) }
                    )
                    AssetClass.entries.forEach { assetClass ->
                        FilterChipText(
                            label = assetClass.shortLabel,
                            selected = uiState.selectedClassFilter == assetClass,
                            onClick = { onSelectClassFilter(assetClass) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (uiState.filteredValuations.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (uiState.holdings.isEmpty()) {
                                "No holdings added yet"
                            } else {
                                "No assets in this category"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (uiState.holdings.isEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            MeridianOutlinedButton(
                                onClick = onNavigateToProfileAdd
                            ) {
                                Text("Add in Profile")
                            }
                        }
                    }
                } else {
                    // Table column labels
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ASSET",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1.25f)
                        )
                        Text(
                            text = "PRICE / 24H",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1.0f)
                        )
                        Text(
                            text = "VALUE / WT",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1.25f)
                        )
                    }

                    HorizontalDivider(color = extended.cardBorder)

                    uiState.filteredValuations.forEachIndexed { index, valuation ->
                        AssetBreakdownRow(
                            valuation = valuation,
                            currency = currency,
                            hidden = hidden,
                            onClick = { onOpenAssetDetail(valuation.holding.id) }
                        )
                        if (index < uiState.filteredValuations.lastIndex) {
                            HorizontalDivider(color = extended.cardBorder.copy(alpha = 0.6f))
                        }
                    }
                }

                if (uiState.portfolioStats.excludedDashboardCount > 0) {
                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = extended.cardBorder.copy(alpha = 0.5f))
                    Spacer(modifier = Modifier.height(8.dp))
                    val count = uiState.portfolioStats.excludedDashboardCount
                    Text(
                        text = "$count ${if (count == 1) "asset" else "assets"} excluded from Dashboard · edit asset in Profile",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    if (assetDetailState != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onCloseAssetDetail,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            AssetPerformanceDetailSheetContent(
                detail = assetDetailState,
                onSelectRange = onSelectDetailTimeRange,
                onEdit = {
                    val target = assetDetailState.valuation.holding
                    onCloseAssetDetail()
                    onEditHolding(target)
                }
            )
        }
    }
}

@Composable
private fun AssetPerformanceDetailSheetContent(
    detail: AssetDetailUiState,
    onSelectRange: (TimeRange) -> Unit,
    onEdit: () -> Unit
) {
    val extended = LocalMeridianColors.current
    val valuation = detail.valuation
    val holding = valuation.holding
    val currency = detail.activeCurrency
    val hidden = detail.hideBalances
    val classColor = extended.colorForClass(holding.assetClass)

    var scrubbedPoint by remember(holding.id, detail.selectedRange) { mutableStateOf<ChartPoint?>(null) }

    val startValue = detail.chartSeries.firstOrNull()?.value ?: valuation.totalValueDisplay
    val displayAmount = scrubbedPoint?.value ?: valuation.totalValueDisplay
    val deltaAmount = if (scrubbedPoint != null) {
        displayAmount - startValue
    } else {
        detail.periodChangeDisplay
    }
    val deltaPercent = if (scrubbedPoint != null && startValue > 0.0) {
        (deltaAmount / startValue) * 100.0
    } else {
        detail.periodChangePercent
    }
    val isPositive = deltaAmount >= -0.004
    val trendColor = if (isPositive) extended.positive else extended.negative

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header: symbol, class badge, name & quick Edit button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(classColor)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = holding.symbol,
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val badgeLabel = when {
                            holding.isRealEstate -> "${holding.propertyCountry.shortLabel} Real Estate"
                            holding.isRetirement401k -> if (holding.isRoth401k) "Roth 401(k)" else "401(k)"
                            holding.isUnvestedEquity -> "Vesting"
                            else -> holding.assetClass.shortLabel
                        }
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = classColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(classColor.copy(alpha = 0.14f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = holding.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            MeridianTonalButton(
                onClick = onEdit,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = "Edit asset",
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Edit", style = MaterialTheme.typography.labelMedium)
            }
        }

        // Hero value + interactive chart
        SleekCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val heroLabel = scrubbedPoint?.label ?: when {
                    holding.isRealEstate && holding.isMortgaged -> "Net Property Equity"
                    holding.isRealEstate -> "Property Value"
                    holding.isRetirement401k && holding.effective401kPenaltyPercent > 0.0 ->
                        "Net 401(k) (-${(holding.effective401kPenaltyPercent * 100.0).toInt()}% Penalty)"
                    holding.isRetirement401k -> if (holding.isRoth401k) "Roth 401(k) Balance" else "401(k) Balance"
                    holding.isUnvestedEquity -> "Net Vesting Value"
                    else -> "Position Value"
                }
                Text(
                    text = heroLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (detail.selectedRange == TimeRange.LIVE) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(extended.positive.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        PulsingStatusDot(color = extended.positive, modifier = Modifier.size(6.dp))
                        Text(
                            text = "LIVE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = extended.positive
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            AnimatedHeroBalance(
                amount = displayAmount,
                currency = currency,
                hidden = hidden
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${
                        Formatters.formatCurrency(deltaAmount, currency, hidden = hidden, signed = true)
                    } (${Formatters.formatPercent(deltaPercent)})",
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = trendColor
                )
                Text(
                    text = scrubbedPoint?.let { "since start" } ?: detail.selectedRange.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            MeridianLineChart(
                points = detail.chartSeries,
                lineColor = trendColor,
                height = 186.dp,
                showConfidenceBand = false,
                showLivePulse = detail.selectedRange == TimeRange.LIVE,
                showBaseline = true,
                animationKey = "${holding.id}_${detail.selectedRange.name}",
                onScrubPointChanged = { scrubbedPoint = it }
            )

            Spacer(modifier = Modifier.height(12.dp))

            PillSelectorRow(
                items = TimeRange.entries,
                selected = detail.selectedRange,
                labelOf = { it.label },
                onSelected = onSelectRange,
                highlightDotPredicate = { it == TimeRange.LIVE }
            )
        }

        // Contextual performance & asset details grid
        if (holding.isRealEstate) {
            val marketValDisplay = holding.propertyMarketValueUsd * detail.fxRateFromUsd
            val mortgageDisplay = holding.effectiveMortgageBalanceUsd * detail.fxRateFromUsd
            val paymentDisplay = holding.mortgageMonthlyPaymentUsd * detail.fxRateFromUsd
            val ltvPct = if (holding.propertyMarketValueUsd > 0.0 && holding.isMortgaged) {
                (holding.effectiveMortgageBalanceUsd / holding.propertyMarketValueUsd) * 100.0
            } else {
                0.0
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Market Valuation",
                    value = Formatters.formatCompactCurrency(marketValDisplay, currency, hidden),
                    subtext = holding.propertyCountry.displayName,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Mortgage Balance",
                    value = if (holding.isMortgaged && holding.effectiveMortgageBalanceUsd > 0.0) {
                        Formatters.formatCompactCurrency(mortgageDisplay, currency, hidden)
                    } else {
                        "Paid Off"
                    },
                    subtext = if (holding.isMortgaged && holding.effectiveMortgageBalanceUsd > 0.0) {
                        "${String.format(Locale.US, "%.0f", ltvPct)}% LTV · ${String.format(Locale.US, "%.2f%%", holding.mortgageAnnualInterestRate * 100.0)} APR"
                    } else {
                        "100% property equity"
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Appreciation Rate",
                    value = "${Formatters.formatAnnualRate(holding.projectedAnnualRate)}/yr",
                    subtext = holding.rateSource,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = if (holding.isMortgaged) "Monthly Payment" else "Portfolio Weight",
                    value = if (holding.isMortgaged && holding.mortgageMonthlyPaymentUsd > 0.0) {
                        "${Formatters.formatCurrency(paymentDisplay, currency, hidden)}/mo"
                    } else if (holding.isMortgaged) {
                        "30Y Est."
                    } else {
                        "${String.format(Locale.US, "%.1f", valuation.weightPercent)}%"
                    },
                    subtext = if (holding.isMortgaged) {
                        "Weight: ${String.format(Locale.US, "%.1f", valuation.weightPercent)}%"
                    } else {
                        "Of total assets"
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            if (holding.propertyAddress.isNotBlank()) {
                SleekCard {
                    Text(
                        text = "PROPERTY ADDRESS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = holding.propertyAddress,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        } else if (holding.isRetirement401k) {
            val empMonthlyDisplay = holding.monthlyContributionUsd * detail.fxRateFromUsd
            val matchMonthlyDisplay = holding.employerMatchMonthlyUsd * detail.fxRateFromUsd
            val totalMonthlyDisplay = holding.totalMonthly401kContributionUsd * detail.fxRateFromUsd
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Tax Treatment",
                    value = if (holding.isRoth401k) "Roth" else "Traditional",
                    subtext = if (holding.isRoth401k) "After-tax growth" else "Pre-tax deferred",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Expected Return",
                    value = "${Formatters.formatAnnualRate(holding.projectedAnnualRate)}/yr",
                    subtext = holding.rateSource,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Monthly Contrib.",
                    value = if (totalMonthlyDisplay > 0.0) {
                        "${Formatters.formatWholeCurrency(totalMonthlyDisplay, currency, hidden)}/mo"
                    } else {
                        "—"
                    },
                    subtext = if (totalMonthlyDisplay > 0.0) {
                        "${Formatters.formatWholeCurrency(empMonthlyDisplay, currency, hidden)} you + ${Formatters.formatWholeCurrency(matchMonthlyDisplay, currency, hidden)} match"
                    } else {
                        "No recurring deposit"
                    },
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Portfolio Weight",
                    value = "${String.format(Locale.US, "%.1f", valuation.weightPercent)}%",
                    subtext = "Of total assets",
                    modifier = Modifier.weight(1f)
                )
            }
            if (holding.effective401kPenaltyPercent > 0.0) {
                val grossDisplay = holding.gross401kBalanceUsd * detail.fxRateFromUsd
                val penDisplay = holding.earlyWithdrawalPenaltyUsd * detail.fxRateFromUsd
                val penPct = (holding.effective401kPenaltyPercent * 100.0).toInt()
                SleekCard {
                    Text(
                        text = "EARLY WITHDRAWAL PENALTY ($penPct%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = extended.negative
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Gross ${Formatters.formatWholeCurrency(grossDisplay, currency, hidden)} − ${Formatters.formatWholeCurrency(penDisplay, currency, hidden)} penalty = ${Formatters.formatWholeCurrency(valuation.totalValueDisplay, currency, hidden)} counted in Total Assets.",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        } else {
            val dayColor = if (valuation.dayChangeDisplay >= -0.004) extended.positive else extended.negative
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = if (valuation.isLiveQuoted) "Live Price" else "Unit Price",
                    value = Formatters.formatCurrency(valuation.unitPriceDisplay, currency, hidden = false),
                    subtext = Formatters.formatPercent(valuation.dayChangePercent) + " 24h",
                    subtextColor = dayColor,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = if (holding.isUnvestedEquity) "Net Shares" else "Quantity",
                    value = Formatters.formatQuantity(valuation.effectiveQuantity),
                    subtext = if (holding.isUnvestedEquity) {
                        "${Formatters.formatQuantity(holding.quantity)} gross · ${(holding.taxWithholdingPercent * 100).toInt()}% tax"
                    } else {
                        "${String.format(Locale.US, "%.1f", valuation.weightPercent)}% of portfolio"
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Today's P&L",
                    value = Formatters.formatCurrency(
                        valuation.dayChangeDisplay,
                        currency,
                        hidden = hidden,
                        signed = true
                    ),
                    subtext = Formatters.formatPercent(valuation.dayChangePercent),
                    subtextColor = dayColor,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Projected Rate",
                    value = "${Formatters.formatAnnualRate(holding.projectedAnnualRate)}/yr",
                    subtext = holding.rateSource,
                    modifier = Modifier.weight(1f)
                )
            }
            if (valuation.costBasisDisplay > 0.0 && valuation.unrealizedGainPercent != null) {
                val pnlColor = if (valuation.unrealizedGainDisplay >= -0.004) extended.positive else extended.negative
                val avgCostDisplay = holding.averageCostUsd * detail.fxRateFromUsd
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = "Cost Basis",
                        value = Formatters.formatCurrency(valuation.costBasisDisplay, currency, hidden),
                        subtext = "Avg ${Formatters.formatCurrency(avgCostDisplay, currency, hidden = false)}",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Unrealized P&L",
                        value = Formatters.formatCurrency(
                            valuation.unrealizedGainDisplay,
                            currency,
                            hidden = hidden,
                            signed = true
                        ),
                        subtext = Formatters.formatPercent(valuation.unrealizedGainPercent),
                        subtextColor = pnlColor,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            if (holding.isUnvestedEquity && holding.vestingEpochDay != null) {
                val vestStr = LocalDate.ofEpochDay(holding.vestingEpochDay).format(vestDateFmt)
                SleekCard {
                    Text(
                        text = "VESTING SCHEDULE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Vests on $vestStr · Auto-merges ${Formatters.formatQuantity(valuation.effectiveQuantity)} net shares after ${(holding.taxWithholdingPercent * 100).toInt()}% withholding.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterChipText(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

@Composable
private fun AssetBreakdownRow(
    valuation: AssetValuation,
    currency: CurrencyCode,
    hidden: Boolean,
    onClick: () -> Unit
) {
    val extended = LocalMeridianColors.current
    val dayColor = if (valuation.dayChangePercent >= -0.004) extended.positive else extended.negative
    val accentDot = extended.colorForClass(valuation.holding.assetClass)
    val holding = valuation.holding

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Asset symbol & quantity
        Row(
            modifier = Modifier.weight(1.25f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accentDot)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = holding.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (holding.isUnvestedEquity) {
                        Text(
                            text = "Vesting",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    } else if (holding.isRealEstate) {
                        Text(
                            text = holding.propertyCountry.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = accentDot,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(accentDot.copy(alpha = 0.16f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    } else if (holding.isRetirement401k) {
                        Text(
                            text = if (holding.isRoth401k) "Roth" else "401(k)",
                            style = MaterialTheme.typography.labelSmall,
                            color = accentDot,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(accentDot.copy(alpha = 0.16f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                val qtySubtitle = when {
                    holding.isUnvestedEquity -> {
                        val vestStr = holding.vestingEpochDay?.let { LocalDate.ofEpochDay(it).format(vestDateFmt) } ?: "Scheduled"
                        "${Formatters.formatQuantity(valuation.effectiveQuantity)} net · $vestStr"
                    }
                    holding.isRealEstate && holding.isMortgaged -> "Equity · Mortgaged"
                    holding.isRealEstate -> "Real Estate · Owned"
                    holding.isRetirement401k -> {
                        val baseLabel = if (holding.isRoth401k) "Roth 401(k)" else "Trad 401(k)"
                        if (holding.effective401kPenaltyPercent > 0.0) {
                            "$baseLabel · -${(holding.effective401kPenaltyPercent * 100.0).toInt()}% pen."
                        } else {
                            if (holding.isRoth401k) "Roth 401(k) · Tax-Free" else "Trad 401(k) · Pre-Tax"
                        }
                    }
                    else -> "${Formatters.formatQuantity(holding.quantity)} · ${holding.assetClass.shortLabel}"
                }
                Text(
                    text = qtySubtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Unit price (or property market value / 401k balance) & 24h change
        val unitText = if (holding.isRealEstate || holding.isRetirement401k) {
            Formatters.formatWholeCurrency(valuation.unitPriceDisplay, currency, hidden = hidden)
        } else {
            Formatters.formatCurrency(valuation.unitPriceDisplay, currency, hidden = false)
        }
        val unitStyle = if (unitText.length >= 13) {
            MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
        } else {
            MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
        }
        Column(
            modifier = Modifier.weight(1.0f),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = unitText,
                style = unitStyle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (holding.isRealEstate || holding.isRetirement401k) {
                    "${Formatters.formatAnnualRate(holding.projectedAnnualRate)}/yr"
                } else {
                    Formatters.formatPercent(valuation.dayChangePercent)
                },
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = dayColor,
                maxLines = 1
            )
        }

        // Total value (or net property equity) & portfolio weight — consistent full currency format
        val totalText = Formatters.formatCurrency(valuation.totalValueDisplay, currency, hidden = hidden)
        val totalStyle = if (totalText.length >= 14) {
            MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
        } else {
            MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        }
        Column(
            modifier = Modifier.weight(1.25f),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = totalText,
                style = totalStyle,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${String.format(Locale.US, "%.1f", valuation.weightPercent)}%",
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}
