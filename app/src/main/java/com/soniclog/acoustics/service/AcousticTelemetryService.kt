package com.soniclog.acoustics.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.soniclog.acoustics.MainActivity
import com.soniclog.acoustics.R
import com.soniclog.acoustics.SonicLogApp
import com.soniclog.acoustics.data.model.SessionKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Optional user-started Microphone Foreground Service for continuous background
 * noise dosimetry or overnight snore telemetry.
 * Strictly numerical dB + 1/3-octave telemetry — ZERO voice/PCM audio files are ever written!
 */
class AcousticTelemetryService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var updateJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? SonicLogApp ?: run {
            stopSelf()
            return START_NOT_STICKY
        }
        val controller = app.container.acousticController

        // Never attempt background microphone FGS restart on null OS intent (API 34-36 restriction)
        if (intent == null) {
            controller.setForegroundServiceActive(false)
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent.action == ACTION_STOP) {
            serviceScope.launch {
                controller.stopAndSaveTelemetrySession()
                controller.stopCapture()
                controller.setForegroundServiceActive(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        // Android 14+ (API 34-36) throws SecurityException if startForeground(MICROPHONE) is invoked without RECORD_AUDIO
        if (!controller.hasRecordAudioPermission()) {
            controller.setForegroundServiceActive(false)
            stopSelf()
            return START_NOT_STICKY
        }

        val kindName = intent.getStringExtra(EXTRA_SESSION_KIND) ?: SessionKind.DOSIMETER_EVIDENCE.name
        val kind = SessionKind.entries.firstOrNull { it.name == kindName } ?: SessionKind.DOSIMETER_EVIDENCE
        val title = intent.getStringExtra(EXTRA_SESSION_TITLE) ?: getString(R.string.notif_channel_name)

        ensureNotificationChannel()
        val initialNotif = buildNotification(title, "Starting 0-audio telemetry…")

        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else 0
        val startedFg = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotif, fgType)
            true
        }.getOrDefault(false)

        if (!startedFg) {
            controller.setForegroundServiceActive(false)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!controller.state.value.isRunning || controller.state.value.isDemoMode) {
            if (!controller.startLiveMicrophone()) {
                controller.setForegroundServiceActive(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (!controller.state.value.isRecordingSession) {
            controller.startTelemetrySession(title = title, kind = kind)
        }
        controller.setForegroundServiceActive(true)

        updateJob?.cancel()
        updateJob = serviceScope.launch {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            while (isActive) {
                val st = controller.state.value
                val body = String.format(
                    Locale.US,
                    "LAeq %.1f dBA · Dose %.1f%% · %d pts · ZERO audio stored",
                    st.spl.laeqDb,
                    st.spl.dosePct,
                    st.recordingRecordCount
                )
                nm.notify(NOTIFICATION_ID, buildNotification(title, body))
                delay(2000L)
            }
        }

        // START_NOT_STICKY is mandatory for microphone FGS on Android 14-16 to prevent illegal background restarts
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val app = application as? SonicLogApp
        app?.container?.acousticController?.setForegroundServiceActive(false)
        updateJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AcousticTelemetryService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_sonic)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_stop_save), stopIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "soniclog_telemetry_channel"
        const val NOTIFICATION_ID = 9001
        const val ACTION_START = "com.soniclog.acoustics.ACTION_START_TELEMETRY"
        const val ACTION_STOP = "com.soniclog.acoustics.ACTION_STOP_TELEMETRY"
        const val EXTRA_SESSION_KIND = "extra_session_kind"
        const val EXTRA_SESSION_TITLE = "extra_session_title"

        fun start(context: Context, title: String, kind: SessionKind): Boolean {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            val intent = Intent(context, AcousticTelemetryService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SESSION_TITLE, title)
                putExtra(EXTRA_SESSION_KIND, kind.name)
            }
            return runCatching {
                context.startForegroundService(intent)
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            val serviceIntent = Intent(context, AcousticTelemetryService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(serviceIntent) }
                .onFailure {
                    // Fallback if service is already idle or app is backgrounded on API 26+
                    runCatching { context.stopService(serviceIntent) }
                }
        }
    }
}
