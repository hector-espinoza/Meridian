package com.meridian.finance.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.meridian.finance.MainActivity

/**
 * Material 3 Jetpack Glance Home Screen Widget displaying Total Assets & Today's Market Change.
 * Automatically masks balances whenever Vault Encryption or Hide Balances is active.
 */
class MeridianPortfolioWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = MeridianWidgetStore.read(context)
        provideContent {
            GlanceTheme {
                WidgetContent(snapshot = snapshot)
            }
        }
    }

    @Composable
    private fun WidgetContent(snapshot: WidgetPortfolioSnapshot) {
        val positiveColor = ColorProvider(Color(0xFF10B981))
        val negativeColor = ColorProvider(Color(0xFFEF4444))
        val mutedColor = ColorProvider(Color(0xFF94A3B8))
        val accentColor = ColorProvider(Color(0xFF34D399))
        val onDarkColor = ColorProvider(Color(0xFFF8FAFC))
        val surfaceDark = ColorProvider(Color(0xFF0F172A))

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(surfaceDark)
                .cornerRadius(20.dp)
                .clickable(actionStartActivity<MainActivity>())
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "MERIDIAN",
                    style = TextStyle(
                        color = accentColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                Text(
                    text = if (snapshot.isMasked && snapshot.maskReason.isNotBlank()) {
                        snapshot.maskReason
                    } else {
                        snapshot.currencyCode
                    },
                    style = TextStyle(
                        color = mutedColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
            }

            Spacer(modifier = GlanceModifier.height(6.dp))

            Text(
                text = snapshot.totalLabel,
                style = TextStyle(
                    color = onDarkColor,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )

            Spacer(modifier = GlanceModifier.height(4.dp))

            val deltaColor = when {
                snapshot.isMasked -> mutedColor
                snapshot.dayChangePositive -> positiveColor
                else -> negativeColor
            }
            Text(
                text = if (snapshot.isMasked) {
                    "Tap to unlock & view live totals"
                } else {
                    "Today: ${snapshot.dayChangeLabel}"
                },
                style = TextStyle(
                    color = deltaColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
        }
    }
}
