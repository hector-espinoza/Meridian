package com.meridian.finance

import com.meridian.finance.domain.csv.PortfolioCsvCodec
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioCsvCodecTest {

    @Test
    fun exportAndImport_roundTripsHoldingsIncludingCostBasisAndQuotes() {
        val original = listOf(
            AssetHolding(
                id = 1L,
                symbol = "VOO",
                name = "Vanguard S&P 500, ETF",
                assetClass = AssetClass.STOCK_ETF,
                quantity = 12.5,
                projectedAnnualRate = 0.114,
                rateSource = "5Y CAGR",
                manualUnitPriceUsd = 540.0,
                lastClosePriceUsd = 540.0,
                lastCloseEpochDay = 20000L,
                createdAtEpochMs = 1000L,
                averageCostUsd = 450.25
            ),
            AssetHolding(
                id = 2L,
                symbol = "AMZN",
                name = "Amazon RSU",
                assetClass = AssetClass.STOCK_ETF,
                quantity = 40.0,
                projectedAnnualRate = 0.15,
                rateSource = "5Y CAGR",
                manualUnitPriceUsd = 220.0,
                lastClosePriceUsd = 220.0,
                lastCloseEpochDay = 20000L,
                createdAtEpochMs = 1001L,
                isVesting = true,
                vestingEpochDay = 21200L,
                taxWithholdingPercent = 0.35,
                includeInDashboard = false,
                includeInForecast = true,
                averageCostUsd = 0.0
            )
        )

        val csv = PortfolioCsvCodec.exportCsv(original)
        assertTrue(csv.contains("\"Vanguard S&P 500, ETF\""))

        val parsed = PortfolioCsvCodec.importCsv(csv)
        assertEquals(0, parsed.skippedRows)
        assertEquals(2, parsed.holdings.size)

        val voo = parsed.holdings[0]
        assertEquals("VOO", voo.symbol)
        assertEquals("Vanguard S&P 500, ETF", voo.name)
        assertEquals(12.5, voo.quantity, 0.0001)
        assertEquals(450.25, voo.averageCostUsd, 0.0001)
        assertEquals(0.114, voo.projectedAnnualRate, 0.0001)

        val amzn = parsed.holdings[1]
        assertTrue(amzn.isUnvestedEquity)
        assertFalse(amzn.includeInDashboard)
        assertEquals(21200L, amzn.vestingEpochDay)
    }

    @Test
    fun exportCsv_neutralizesFormulaInjectionPrefixes() {
        val tricky = listOf(
            AssetHolding(
                symbol = "TEST",
                name = "=cmd|' /C calc'!A0",
                assetClass = AssetClass.STOCK_ETF,
                quantity = 1.0,
                projectedAnnualRate = 0.08,
                rateSource = "User",
                manualUnitPriceUsd = 10.0,
                lastClosePriceUsd = 10.0,
                lastCloseEpochDay = 0L,
                createdAtEpochMs = 0L
            )
        )
        val csv = PortfolioCsvCodec.exportCsv(tricky)
        assertTrue(csv.contains("'=cmd"))
    }

    @Test
    fun importCsv_skipsMalformedRowsGracefully() {
        val raw = """
            symbol,name,asset_class,quantity,unit_price_usd,cost_basis_usd
            AAPL,Apple Inc.,STOCK_ETF,10,230.0,180.0
            ,Missing Symbol,STOCK_ETF,5,100.0,80.0
            BADQTY,Bad Qty,STOCK_ETF,-3,100.0,80.0
            BTC-USD,Bitcoin,CRYPTO,0.25,90000.0,60000.0
        """.trimIndent()

        val result = PortfolioCsvCodec.importCsv(raw)
        assertEquals(2, result.holdings.size)
        assertEquals(2, result.skippedRows)
        assertEquals("AAPL", result.holdings[0].symbol)
        assertEquals("BTC-USD", result.holdings[1].symbol)
        assertEquals(AssetClass.CRYPTO, result.holdings[1].assetClass)
    }
}
