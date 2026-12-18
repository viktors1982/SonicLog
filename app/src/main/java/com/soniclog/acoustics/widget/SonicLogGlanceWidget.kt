package com.soniclog.acoustics.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.soniclog.acoustics.MainActivity
import com.soniclog.acoustics.SonicLogApp
import com.soniclog.acoustics.util.AppLocaleManager
import java.util.Locale

class SonicLogGlanceWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? SonicLogApp
        val isLv = AppLocaleManager.isLatvianActive(context)
        var laeqText = "--.-"
        var doseText = if (isLv) "Deva 0.0%" else "Dose 0.0%"
        var subText = if (isLv) "Nav sesiju · Pieskarieties" else "No sessions yet · Tap to launch"
        var tierText = "IEC 61672"

        if (app != null) {
            runCatching {
                val live = app.container.acousticController.state.value
                val latest = app.container.repository.getLatestSession()
                if (live.isRunning) {
                    laeqText = String.format(Locale.US, "%.1f", live.spl.laeqDb)
                    doseText = String.format(Locale.US, "%s %.1f%%", if (isLv) "Deva" else "Dose", live.spl.dosePct)
                    subText = if (live.isDemoMode) {
                        "DEMO · ${live.activeDemoScenario.name}"
                    } else {
                        "LIVE · ${live.activeAudioSourceLabel}"
                    }
                    tierText = live.calibrationTier.name
                } else if (latest != null) {
                    laeqText = String.format(Locale.US, "%.1f", latest.laeqDb)
                    doseText = String.format(Locale.US, "%s %.1f%%", if (isLv) "Deva" else "Dose", latest.dosePct)
                    subText = latest.title.take(30)
                    tierText = if (latest.chainValid) "SHA-256 OK" else "CHECK CHAIN"
                }
            }
        }

        provideContent {
            SonicWidgetContent(
                laeqText = laeqText,
                doseText = doseText,
                subText = subText,
                tierText = tierText
            )
        }
    }

    companion object {
        suspend fun refreshAll(context: Context) {
            SonicLogGlanceWidget().updateAll(context)
        }
    }
}

@Composable
private fun SonicWidgetContent(
    laeqText: String,
    doseText: String,
    subText: String,
    tierText: String
) {
    val hotPink = ColorProvider(Color(0xFFEC4899))
    val pinkBright = ColorProvider(Color(0xFFF472B6))
    val emerald = ColorProvider(Color(0xFF10B981))
    val white = ColorProvider(Color(0xFFFDF2F8))
    val muted = ColorProvider(Color(0xFF94A3B8))

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(Color(0xFF0A0308))
            .cornerRadius(20.dp)
            .padding(14.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "SonicLog",
                style = TextStyle(color = hotPink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Text(
                text = "0 INTERNET",
                style = TextStyle(color = muted, fontSize = 10.sp)
            )
        }
        Spacer(modifier = GlanceModifier.height(6.dp))
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = laeqText,
                style = TextStyle(color = white, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            )
            Spacer(modifier = GlanceModifier.width(5.dp))
            Text(
                text = "dBA LAeq",
                style = TextStyle(color = pinkBright, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            )
        }
        Spacer(modifier = GlanceModifier.height(4.dp))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            Text(
                text = doseText,
                style = TextStyle(color = emerald, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Text(
                text = tierText,
                style = TextStyle(color = muted, fontSize = 10.sp)
            )
        }
        Spacer(modifier = GlanceModifier.height(2.dp))
        Text(
            text = subText,
            style = TextStyle(color = muted, fontSize = 10.sp)
        )
    }
}

class SonicLogWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SonicLogGlanceWidget()
}
