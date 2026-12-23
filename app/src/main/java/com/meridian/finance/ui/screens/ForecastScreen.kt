package com.meridian.finance.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meridian.finance.domain.calculator.PortfolioCalculator
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetForecastRow
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.ChartPoint
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.ForecastHorizon
import com.meridian.finance.ui.ForecastDetailUiState
import com.meridian.finance.ui.MeridianUiState
import com.meridian.finance.ui.components.AnimatedHeroBalance
import com.meridian.finance.ui.components.CurrencyConversionBar
import com.meridian.finance.ui.components.MeridianLineChart
import com.meridian.finance.ui.components.MeridianOutlinedButton
import com.meridian.finance.ui.components.MeridianScreenHeader
import com.meridian.finance.ui.components.MeridianTonalButton
import com.meridian.finance.ui.components.MetricTile
import com.meridian.finance.ui.components.PillSelectorRow
import com.meridian.finance.ui.components.SleekCard
import com.meridian.finance.ui.theme.LocalMeridianColors
import com.meridian.finance.ui.util.Formatters
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val forecastVestDateFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForecastScreen(
    uiState: MeridianUiState,
    forecastDetailState: ForecastDetailUiState?,
    isVaultEncrypted: Boolean,
    onLockVaultNow: () -> Unit,
    onToggleHideBalances: () -> Unit,
    onRefreshLive: () -> Unit,
    onSelectHorizon: (ForecastHorizon) -> Unit,
    onToggleConvertCurrency: (Boolean) -> Unit,
    onNavigateToProfileAdd: () -> Unit,
    onOpenAssetDetail: (Long) -> Unit,
    onCloseAssetDetail: () -> Unit,
    onSelectDetailHorizon: (ForecastHorizon) -> Unit,
    onEditHolding: (AssetHolding) -> Unit,
    modifier: Modifier = Modifier
) {
    val extended = LocalMeridianColors.current
    val prefs = uiState.preferences
    val currency = uiState.activeCurrency
    val hidden = prefs.hideBalances
    val forecast = uiState.forecastSummary

    var scrubbedPoint by remember(uiState.forecastHorizon) {
        mutableStateOf<ChartPoint?>(null)
    }

    val displayedYear = scrubbedPoint?.let {
        Instant.ofEpochMilli(it.timestampEpochMs).atZone(ZoneId.of("America/New_York")).year
    } ?: forecast.targetYear
    val displayedValue = scrubbedPoint?.value ?: forecast.projectedBaseDisplay
    val displayedLow = scrubbedPoint?.lowBand ?: forecast.projectedConservativeDisplay
    val displayedHigh = scrubbedPoint?.highBand ?: forecast.projectedOptimisticDisplay
    val displayedGain = if (scrubbedPoint != null) {
        displayedValue - forecast.currentTotalDisplay
    } else {
        forecast.totalProjectedGainDisplay
    }
    val displayedGainPct = if (scrubbedPoint != null && forecast.currentTotalDisplay > 0.0) {
        (displayedGain / forecast.currentTotalDisplay) * 100.0
    } else {
        forecast.totalProjectedGainPercent
    }
    val isPositive = displayedGain >= -0.004
    val accentColor = if (isPositive) MaterialTheme.colorScheme.primary else extended.negative

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Header mirroring DashboardScreen (exact same height & right-side actions)
        item {
            val eqLabel = if (prefs.equityMeanReversionEnabled) "Equity tapered" else "Equity pure compound"
            val crLabel = if (prefs.cryptoHalvingConfig.enabled) {
                val cyc = String.format(Locale.US, "%.0fY", prefs.cryptoHalvingConfig.cycleLengthYears)
                "Crypto $cyc halving"
            } else {
                "Crypto CAGR"
            }
            val hasIncludedRealEstate = uiState.holdings.any { it.isRealEstate && it.includeInForecast }
            val reLabel = if (hasIncludedRealEstate) {
                if (prefs.realEstateStabilizationEnabled) " · RE stabilized" else " · RE uncapped"
            } else {
                ""
            }
            MeridianScreenHeader(
                title = "Forecast",
                subtitle = "$eqLabel · $crLabel$reLabel",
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

        // Hero Projected Value + Confidence Band Chart Card (identical sizing & rhythm to DashboardScreen)
        item {
            SleekCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = scrubbedPoint?.label ?: "Projected Total · ${forecast.horizon.label}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${String.format(Locale.US, "%.2f", forecast.growthMultiple)}x",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(accentColor.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                AnimatedHeroBalance(
                    amount = displayedValue,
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
                            Formatters.formatCompactCurrency(displayedGain, currency, hidden)
                        } (${Formatters.formatPercent(displayedGainPct)})",
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (scrubbedPoint != null) "vs today" else "projected growth",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = if (forecast.series.size >= 2) {
                        "Year: $displayedYear · Range: ${
                            Formatters.formatCompactCurrency(displayedLow, currency, hidden)
                        } – ${
                            Formatters.formatCompactCurrency(displayedHigh, currency, hidden)
                        }"
                    } else {
                        "Year: $displayedYear"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(14.dp))

                MeridianLineChart(
                    points = forecast.series,
                    lineColor = accentColor,
                    height = 208.dp,
                    showConfidenceBand = true,
                    showLivePulse = false,
                    animationKey = "${forecast.horizon.name}_${prefs.equityMeanReversionEnabled}_${prefs.realEstateStabilizationEnabled}_${prefs.cryptoHalvingConfig}_${forecast.assetRows.size}",
                    onScrubPointChanged = { scrubbedPoint = it }
                )

                Spacer(modifier = Modifier.height(12.dp))

                PillSelectorRow(
                    items = ForecastHorizon.entries,
                    selected = uiState.forecastHorizon,
                    labelOf = { it.label },
                    onSelected = onSelectHorizon
                )
            }
        }

        // Forecast Key Statistics Grid
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = "Weighted Avg Rate",
                        value = Formatters.formatAnnualRate(forecast.weightedCagr),
                        subtext = "Portfolio CAGR",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Doubling Time",
                        value = forecast.doublingYears?.let {
                            String.format(Locale.US, "%.1f yrs", it)
                        } ?: "—",
                        subtext = "At current rate",
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = "Est. Yield in ${forecast.horizon.label}",
                        value = Formatters.formatCompactCurrency(
                            forecast.estimatedAnnualYieldAtHorizonDisplay,
                            currency,
                            hidden
                        ),
                        subtext = "Projected / year",
                        subtextColor = extended.positive,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Conservative / High",
                        value = Formatters.formatCompactCurrency(
                            forecast.projectedConservativeDisplay,
                            currency,
                            hidden
                        ),
                        subtext = "Up to ${
                            Formatters.formatCompactCurrency(
                                forecast.projectedOptimisticDisplay,
                                currency,
                                hidden
                            )
                        }",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Projected Per-Asset Breakdown Table
        item {
            SleekCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Asset Projections",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "In ${forecast.horizon.label} · Tap for details",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (forecast.assetRows.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Add assets to generate future projections",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        MeridianOutlinedButton(
                            onClick = onNavigateToProfileAdd
                        ) {
                            Text("Manage Holdings")
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Text(
                            text = "ASSET / RATE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1.25f)
                        )
                        Text(
                            text = "TODAY",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1.0f)
                        )
                        Text(
                            text = "${forecast.horizon.label} / GAIN",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1.25f)
                        )
                    }

                    HorizontalDivider(color = extended.cardBorder)

                    val groupedRows = remember(forecast.assetRows) {
                        PortfolioCalculator.groupForecastRowsForDisplay(forecast.assetRows)
                    }

                    groupedRows.forEachIndexed { index, group ->
                        if (group.isGrouped) {
                            ForecastVestingGroupItem(
                                group = group,
                                currency = currency,
                                hidden = hidden,
                                onOpenAssetDetail = onOpenAssetDetail
                            )
                        } else {
                            val singleRow = group.primaryRow ?: group.vestingRows.first()
                            ForecastAssetRowItem(
                                row = singleRow,
                                currency = currency,
                                hidden = hidden,
                                onClick = { onOpenAssetDetail(singleRow.holdingId) }
                            )
                        }
                        if (index < groupedRows.lastIndex) {
                            HorizontalDivider(color = extended.cardBorder.copy(alpha = 0.6f))
                        }
                    }
                }

                if (forecast.excludedForecastCount > 0) {
                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = extended.cardBorder.copy(alpha = 0.5f))
                    Spacer(modifier = Modifier.height(8.dp))
                    val count = forecast.excludedForecastCount
                    Text(
                        text = "$count ${if (count == 1) "asset" else "assets"} excluded from Forecast · edit asset in Profile",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Text(
                text = "Projections compound each asset's historical or custom annual rate for illustration only and do not guarantee future market performance.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    if (forecastDetailState != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onCloseAssetDetail,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            ForecastAssetDetailSheetContent(
                detail = forecastDetailState,
                onSelectHorizon = onSelectDetailHorizon,
                onEdit = {
                    val target = forecastDetailState.forecast.holding
                    onCloseAssetDetail()
                    onEditHolding(target)
                }
            )
        }
    }
}

@Composable
private fun ForecastAssetDetailSheetContent(
    detail: ForecastDetailUiState,
    onSelectHorizon: (ForecastHorizon) -> Unit,
    onEdit: () -> Unit
) {
    val extended = LocalMeridianColors.current
    val sf = detail.forecast
    val holding = sf.holding
    val currency = detail.activeCurrency
    val hidden = detail.hideBalances
    val classColor = extended.colorForClass(holding.assetClass)

    var scrubbedPoint by remember(holding.id, detail.selectedHorizon) { mutableStateOf<ChartPoint?>(null) }

    val displayedYear = scrubbedPoint?.let {
        Instant.ofEpochMilli(it.timestampEpochMs).atZone(ZoneId.of("America/New_York")).year
    } ?: sf.targetYear
    val displayedValue = scrubbedPoint?.value ?: sf.projectedBaseDisplay
    val displayedLow = scrubbedPoint?.lowBand ?: sf.projectedConservativeDisplay
    val displayedHigh = scrubbedPoint?.highBand ?: sf.projectedOptimisticDisplay
    val displayedGain = if (scrubbedPoint != null) {
        displayedValue - sf.currentValueDisplay
    } else {
        sf.projectedGainDisplay
    }
    val displayedGainPct = if (scrubbedPoint != null && sf.currentValueDisplay > 0.0) {
        (displayedGain / sf.currentValueDisplay) * 100.0
    } else {
        sf.projectedGainPercent
    }
    val isPositive = displayedGain >= -0.004
    val accentColor = if (isPositive) MaterialTheme.colorScheme.primary else extended.negative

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

        // Hero projected value + confidence band chart
        SleekCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val heroLabel = scrubbedPoint?.label ?: when {
                    holding.isRealEstate -> "Projected Property Equity · ${sf.horizon.label}"
                    holding.isRetirement401k && holding.effective401kPenaltyPercent > 0.0 ->
                        "Projected Net 401(k) · ${sf.horizon.label}"
                    holding.isRetirement401k -> "Projected 401(k) · ${sf.horizon.label}"
                    holding.isUnvestedEquity -> "Projected Net Vesting · ${sf.horizon.label}"
                    else -> "Projected Value · ${sf.horizon.label}"
                }
                Text(
                    text = heroLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${String.format(Locale.US, "%.2f", sf.growthMultiple)}x",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = accentColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(accentColor.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            AnimatedHeroBalance(
                amount = displayedValue,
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
                        Formatters.formatCompactCurrency(displayedGain, currency, hidden)
                    } (${Formatters.formatPercent(displayedGainPct)})",
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = accentColor
                )
                Text(
                    text = if (scrubbedPoint != null) "vs today" else "projected growth",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (sf.series.size >= 2) {
                    "Year: $displayedYear · Range: ${
                        Formatters.formatCompactCurrency(displayedLow, currency, hidden)
                    } – ${
                        Formatters.formatCompactCurrency(displayedHigh, currency, hidden)
                    }"
                } else {
                    "Year: $displayedYear"
                },
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            MeridianLineChart(
                points = sf.series,
                lineColor = accentColor,
                height = 186.dp,
                showConfidenceBand = true,
                showLivePulse = false,
                animationKey = "${holding.id}_${detail.selectedHorizon.name}",
                onScrubPointChanged = { scrubbedPoint = it }
            )

            Spacer(modifier = Modifier.height(12.dp))

            PillSelectorRow(
                items = ForecastHorizon.entries,
                selected = detail.selectedHorizon,
                labelOf = { it.label },
                onSelected = onSelectHorizon
            )
        }

        // Contextual forecast metrics per asset class
        if (holding.isRetirement401k && sf.retirement401kProjection != null) {
            val rp = sf.retirement401kProjection
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Current Balance",
                    value = Formatters.formatCompactCurrency(sf.currentValueDisplay, currency, hidden),
                    subtext = if (holding.isRoth401k) "Roth (After-Tax)" else "Traditional (Pre-Tax)",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Investment Growth",
                    value = Formatters.formatCompactCurrency(rp.totalInvestmentGrowth, currency, hidden),
                    subtext = "${Formatters.formatAnnualRate(holding.projectedAnnualRate)}/yr compounded",
                    subtextColor = extended.positive,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Your Contributions",
                    value = Formatters.formatCompactCurrency(rp.totalEmployeeContributions, currency, hidden),
                    subtext = "${Formatters.formatWholeCurrency(holding.monthlyContributionUsd * detail.fxRateFromUsd, currency, hidden)}/mo × ${sf.horizon.years}Y",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Employer Match",
                    value = Formatters.formatCompactCurrency(rp.totalEmployerMatch, currency, hidden),
                    subtext = "${Formatters.formatWholeCurrency(holding.employerMatchMonthlyUsd * detail.fxRateFromUsd, currency, hidden)}/mo × ${sf.horizon.years}Y",
                    subtextColor = if (rp.totalEmployerMatch > 0.0) extended.positive else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
            }
            if (holding.effective401kPenaltyPercent > 0.0) {
                val penPct = (holding.effective401kPenaltyPercent * 100.0).toInt()
                SleekCard {
                    Text(
                        text = "EARLY WITHDRAWAL PENALTY ($penPct%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = extended.negative
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Projected gross ${Formatters.formatWholeCurrency(rp.grossProjectedBalance, currency, hidden)} − ${Formatters.formatWholeCurrency(rp.penaltyAmount, currency, hidden)} penalty = ${Formatters.formatWholeCurrency(rp.projectedBalance, currency, hidden)} net in ${sf.targetYear}.",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        } else if (holding.isRealEstate && sf.realEstateProjection != null) {
            val re = sf.realEstateProjection
            val principalPaid = ((holding.effectiveMortgageBalanceUsd * detail.fxRateFromUsd) - re.remainingMortgage).coerceAtLeast(0.0)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Today's Equity",
                    value = Formatters.formatCompactCurrency(sf.currentValueDisplay, currency, hidden),
                    subtext = holding.propertyCountry.displayName,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Property in ${sf.targetYear}",
                    value = Formatters.formatCompactCurrency(re.projectedPropertyValue, currency, hidden),
                    subtext = "${Formatters.formatAnnualRate(sf.effectiveRateAtHorizon)}/yr marginal",
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Mortgage in ${sf.targetYear}",
                    value = if (re.remainingMortgage > 0.5) {
                        Formatters.formatCompactCurrency(re.remainingMortgage, currency, hidden)
                    } else {
                        "Paid Off"
                    },
                    subtext = if (holding.isMortgaged) {
                        "${Formatters.formatCompactCurrency(principalPaid, currency, hidden)} principal paid"
                    } else {
                        "100% owned"
                    },
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Range in ${sf.targetYear}",
                    value = Formatters.formatCompactCurrency(sf.projectedConservativeDisplay, currency, hidden),
                    subtext = "Up to ${Formatters.formatCompactCurrency(sf.projectedOptimisticDisplay, currency, hidden)}",
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = if (holding.isUnvestedEquity) "Current Status" else "Today's Value",
                    value = if (holding.isUnvestedEquity && sf.currentValueDisplay <= 0.0) {
                        "Unvested"
                    } else {
                        Formatters.formatCompactCurrency(sf.currentValueDisplay, currency, hidden)
                    },
                    subtext = if (holding.isUnvestedEquity) {
                        "${Formatters.formatQuantity(holding.effectiveQuantity)} net shares"
                    } else {
                        "${Formatters.formatQuantity(holding.effectiveQuantity)} · ${holding.assetClass.shortLabel}"
                    },
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Projection Rate",
                    value = "${Formatters.formatAnnualRate(sf.effectiveRateAtHorizon)}/yr",
                    subtext = sf.modelLabel.ifBlank { holding.rateSource },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Conservative (${sf.targetYear})",
                    value = Formatters.formatCompactCurrency(sf.projectedConservativeDisplay, currency, hidden),
                    subtext = "Lower confidence bound",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Optimistic (${sf.targetYear})",
                    value = Formatters.formatCompactCurrency(sf.projectedOptimisticDisplay, currency, hidden),
                    subtext = "Upper confidence bound",
                    subtextColor = extended.positive,
                    modifier = Modifier.weight(1f)
                )
            }
            if (holding.isUnvestedEquity && holding.vestingEpochDay != null) {
                val vestStr = LocalDate.ofEpochDay(holding.vestingEpochDay).format(forecastVestDateFmt)
                SleekCard {
                    Text(
                        text = "VESTING SCHEDULE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Vests on $vestStr · Compounds ${Formatters.formatQuantity(holding.effectiveQuantity)} net shares after ${(holding.taxWithholdingPercent * 100).toInt()}% tax withholding.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun ForecastVestingGroupItem(
    group: PortfolioCalculator.ForecastAssetGroup,
    currency: CurrencyCode,
    hidden: Boolean,
    onOpenAssetDetail: (Long) -> Unit
) {
    val extended = LocalMeridianColors.current
    val classColor = extended.colorForClass(group.assetClass)
    var expanded by rememberSaveable(group.symbol) { mutableStateOf(false) }

    val countLabel = if (group.primaryRow != null) {
        "Vested + ${group.vestingRows.size} vesting"
    } else {
        "${group.vestingRows.size} vesting"
    }
    val combinedTodayText = if (group.totalCurrentDisplay <= 0.0) {
        "Unvested"
    } else {
        Formatters.formatWholeCurrency(group.totalCurrentDisplay, currency, hidden)
    }
    val combinedProjText = Formatters.formatWholeCurrency(group.totalProjectedDisplay, currency, hidden)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        // Collapsible group header showing combined ticker totals
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1.25f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(classColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = group.symbol,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                            contentDescription = if (expanded) "Collapse tranches" else "Expand tranches",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = "$countLabel · ${String.format(Locale.US, "%.0f", group.totalFutureWeightPercent)}% wt",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Text(
                text = combinedTodayText,
                style = if (combinedTodayText.length >= 12) {
                    MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                } else {
                    MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1.0f)
            )

            Column(
                modifier = Modifier.weight(1.25f),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = combinedProjText,
                    style = if (combinedProjText.length >= 12) {
                        MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                    } else {
                        MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
                    },
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (expanded) "Hide lots" else "Show lots",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
            }
        }

        // Collapsible grouped rows: vested holding first (if present), then vesting tranches ordered by vesting date
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, start = 12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                val orderedRows = buildList {
                    group.primaryRow?.let { add(it) }
                    addAll(group.vestingRows)
                }
                orderedRows.forEachIndexed { idx, subRow ->
                    ForecastGroupedSubRowItem(
                        row = subRow,
                        currency = currency,
                        hidden = hidden,
                        onClick = { onOpenAssetDetail(subRow.holdingId) }
                    )
                    if (idx < orderedRows.lastIndex) {
                        HorizontalDivider(color = extended.cardBorder.copy(alpha = 0.45f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ForecastGroupedSubRowItem(
    row: AssetForecastRow,
    currency: CurrencyCode,
    hidden: Boolean,
    onClick: () -> Unit
) {
    val extended = LocalMeridianColors.current
    val gainColor = if (row.projectedGainPercent >= 0.0) extended.positive else extended.negative
    val todayText = if (row.isVesting && row.currentValueDisplay <= 0.0) {
        "Unvested"
    } else {
        Formatters.formatWholeCurrency(row.currentValueDisplay, currency, hidden)
    }
    val projText = Formatters.formatWholeCurrency(row.projectedValueDisplay, currency, hidden)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1.25f)) {
            Text(
                text = if (row.isVesting) {
                    row.modelLabel.ifBlank { "Vesting tranche" }
                } else {
                    "Vested · ${row.modelLabel}"
                },
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = if (row.isVesting) FontWeight.Medium else FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${Formatters.formatAnnualRate(row.annualRate)}/yr · ${
                    String.format(Locale.US, "%.1f", row.futureWeightPercent)
                }% wt",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            text = todayText,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.0f)
        )

        Column(
            modifier = Modifier.weight(1.25f),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = projText,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = Formatters.formatPercent(row.projectedGainPercent),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = gainColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ForecastAssetRowItem(
    row: AssetForecastRow,
    currency: CurrencyCode,
    hidden: Boolean,
    onClick: () -> Unit
) {
    val extended = LocalMeridianColors.current
    val gainColor = if (row.projectedGainPercent >= 0.0) extended.positive else extended.negative
    val classColor = extended.colorForClass(row.assetClass)
    val todayText = if (row.isVesting && row.currentValueDisplay <= 0.0) {
        "Unvested"
    } else {
        Formatters.formatWholeCurrency(row.currentValueDisplay, currency, hidden)
    }
    val projText = Formatters.formatWholeCurrency(row.projectedValueDisplay, currency, hidden)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1.25f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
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
                        text = row.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (row.isVesting) {
                        Text(
                            text = "Vesting",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    } else if (row.assetClass == AssetClass.RETIREMENT_401K) {
                        Text(
                            text = "401(k)",
                            style = MaterialTheme.typography.labelSmall,
                            color = classColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(classColor.copy(alpha = 0.16f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = row.modelLabel.ifBlank {
                        "${Formatters.formatAnnualRate(row.annualRate)}/yr · ${
                            String.format(Locale.US, "%.0f", row.futureWeightPercent)
                        }% wt"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Text(
            text = todayText,
            style = if (todayText.length >= 12) {
                MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
            } else {
                MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.0f)
        )

        Column(
            modifier = Modifier.weight(1.25f),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = projText,
                style = if (projText.length >= 12) {
                    MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                } else {
                    MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
                },
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = Formatters.formatPercent(row.projectedGainPercent),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = gainColor,
                maxLines = 1
            )
        }
    }
}
