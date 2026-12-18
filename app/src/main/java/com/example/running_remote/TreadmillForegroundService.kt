package com.example.running_remote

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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Foreground Service that keeps the BLE treadmill connection and Routine timer alive
 * when the phone is locked, and shows a lock-screen media-style notification with:
 * Pause / Resume, Speed -0.5, Speed +0.5, and Stop.
 */
class TreadmillForegroundService : Service() {

    private lateinit var controller: TreadmillBleController
    private var mediaSession: MediaSession? = null
    private var isInForeground = false

    override fun onCreate() {
        super.onCreate()
        controller = TreadmillManager.get(applicationContext)
        createNotificationChannel()
        initMediaSession()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                shutdownService()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> controller.togglePauseResume()
            ACTION_SPEED_DOWN -> controller.adjustSpeed(-0.5f)
            ACTION_SPEED_UP -> controller.adjustSpeed(+0.5f)
            ACTION_STOP_TREADMILL -> {
                controller.stopTreadmill()
                shutdownService()
                return START_NOT_STICKY
            }
            ACTION_START_OR_UPDATE, ACTION_UPDATE_ONLY, null -> {
                if (controller.runState == TreadmillRunState.STOPPED) {
                    shutdownService()
                    return START_NOT_STICKY
                }
            }
        }

        if (controller.runState == TreadmillRunState.STOPPED) {
            shutdownService()
            return START_NOT_STICKY
        }

        updateMediaSessionAndNotification()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    private fun initMediaSession() {
        val session = MediaSession(this, "RunningRemoteSession")
        session.setSessionActivity(buildOpenAppPendingIntent())
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() {
                controller.resumeTreadmill()
                updateMediaSessionAndNotification()
            }

            override fun onPause() {
                controller.pauseTreadmill()
                updateMediaSessionAndNotification()
            }

            override fun onStop() {
                controller.stopTreadmill()
                shutdownService()
            }

            override fun onSkipToPrevious() {
                controller.adjustSpeed(-0.5f)
                updateMediaSessionAndNotification()
            }

            override fun onSkipToNext() {
                controller.adjustSpeed(+0.5f)
                updateMediaSessionAndNotification()
            }

            override fun onCustomAction(action: String, extras: Bundle?) {
                when (action) {
                    CUSTOM_SPEED_DOWN -> {
                        controller.adjustSpeed(-0.5f)
                        updateMediaSessionAndNotification()
                    }
                    CUSTOM_SPEED_UP -> {
                        controller.adjustSpeed(+0.5f)
                        updateMediaSessionAndNotification()
                    }
                    CUSTOM_STOP -> {
                        controller.stopTreadmill()
                        shutdownService()
                    }
                }
            }
        })
        session.isActive = true
        mediaSession = session
    }

    private fun updateMediaSessionAndNotification() {
        val session = mediaSession ?: return
        val isPaused = controller.runState == TreadmillRunState.PAUSED
        val speedStr = String.format(Locale.ROOT, "%.1f km/h", controller.getEffectiveSpeedKmh())
        val elapsedSec = controller.getDisplayElapsedSeconds()
        val timeStr = String.format(Locale.ROOT, "%02d:%02d", elapsedSec / 60, elapsedSec % 60)

        val title = if (isPaused) {
            "PAUSADA • $speedStr ($timeStr)"
        } else {
            "$speedStr • $timeStr"
        }

        val routine = controller.activeRoutine
        val subtitle = if (routine != null) {
            val nextInfo = controller.getNextRoutineEventSummary()
            if (nextInfo != null) "${routine.name} • $nextInfo" else "Rutina: ${routine.name}"
        } else {
            "Modo Manual • ${controller.connectedDeviceName ?: controller.savedAlias}"
        }

        val durationMs = routine?.autoStopMinute?.let { it * 60_000L } ?: 0L
        val metadataBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, createSpeedArtworkBitmap(controller.getEffectiveSpeedKmh(), isPaused))
        if (durationMs > 0L) {
            metadataBuilder.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
        }
        session.setMetadata(metadataBuilder.build())

        // On Android 13+, Media Controls derive buttons directly from PlaybackState:
        // Slot 1: Play / Pause (from state)
        // Slot 2: Custom Action 1 (-0.5 km/h) because ACTION_SKIP_TO_PREVIOUS is omitted
        // Slot 3: Custom Action 2 (+0.5 km/h) because ACTION_SKIP_TO_NEXT is omitted
        // Slot 4: Custom Action 3 (STOP)
        val playbackState = PlaybackState.Builder()
            .setState(
                if (isPaused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING,
                elapsedSec * 1000L,
                if (isPaused) 0f else 1f
            )
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_STOP
            )
            .addCustomAction(
                PlaybackState.CustomAction.Builder(
                    CUSTOM_SPEED_DOWN,
                    "-0.5 km/h",
                    R.drawable.ic_notif_minus
                ).build()
            )
            .addCustomAction(
                PlaybackState.CustomAction.Builder(
                    CUSTOM_SPEED_UP,
                    "+0.5 km/h",
                    R.drawable.ic_notif_plus
                ).build()
            )
            .addCustomAction(
                PlaybackState.CustomAction.Builder(
                    CUSTOM_STOP,
                    "Stop",
                    R.drawable.ic_notif_stop
                ).build()
            )
            .build()
        session.setPlaybackState(playbackState)

        val notification = buildNotification(session, title, subtitle, isPaused)

        if (!isInForeground) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                isInForeground = true
            } catch (e: Exception) {
                controller.log("Aviso notificación FGS: ${e.message}")
            }
        } else {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(
        session: MediaSession,
        title: String,
        subtitle: String,
        isPaused: Boolean
    ): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val pausePlayIcon = if (isPaused) R.drawable.ic_notif_play else R.drawable.ic_notif_pause
        val pausePlayTitle = if (isPaused) "Reanudar" else "Pausa"

        val minusAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notif_minus),
            "-0.5",
            buildServicePendingIntent(ACTION_SPEED_DOWN, 101)
        ).build()

        val pausePlayAction = Notification.Action.Builder(
            Icon.createWithResource(this, pausePlayIcon),
            pausePlayTitle,
            buildServicePendingIntent(ACTION_TOGGLE_PAUSE, 102)
        ).build()

        val plusAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notif_plus),
            "+0.5",
            buildServicePendingIntent(ACTION_SPEED_UP, 103)
        ).build()

        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notif_stop),
            "Stop",
            buildServicePendingIntent(ACTION_STOP_TREADMILL, 104)
        ).build()

        val mediaStyle = Notification.MediaStyle()
            .setMediaSession(session.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)

        return builder
            .setSmallIcon(R.drawable.ic_notif_treadmill)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(buildOpenAppPendingIntent())
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(minusAction)
            .addAction(pausePlayAction)
            .addAction(plusAction)
            .addAction(stopAction)
            .setStyle(mediaStyle)
            .build()
    }

    private fun createSpeedArtworkBitmap(speedKmh: Float, isPaused: Boolean): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isPaused) Color.parseColor("#3B2F12") else Color.parseColor("#0F172A")
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 10f
            color = if (isPaused) Color.parseColor("#F59E0B") else Color.parseColor("#4ADE80")
        }
        canvas.drawRoundRect(RectF(16f, 16f, size - 16f, size - 16f), 42f, 42f, ringPaint)

        val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isPaused) Color.parseColor("#FBBF24") else Color.parseColor("#4ADE80")
            textSize = 96f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(String.format(Locale.ROOT, "%.1f", speedKmh), size / 2f, 145f, speedPaint)

        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(if (isPaused) "PAUSA" else "KM/H", size / 2f, 195f, unitPaint)

        return bmp
    }

    private fun buildOpenAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            100,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildServicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, TreadmillForegroundService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Control de Cinta en Segundo Plano",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Muestra los controles de velocidad, pausa y stop en la pantalla bloqueada"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun shutdownService() {
        mediaSession?.isActive = false
        if (isInForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isInForeground = false
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm?.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    companion object {
        private const val CHANNEL_ID = "treadmill_control_channel"
        private const val NOTIFICATION_ID = 4321

        private const val ACTION_START_OR_UPDATE = "com.example.running_remote.ACTION_START_OR_UPDATE"
        private const val ACTION_UPDATE_ONLY = "com.example.running_remote.ACTION_UPDATE_ONLY"
        private const val ACTION_STOP_SERVICE = "com.example.running_remote.ACTION_STOP_SERVICE"
        private const val ACTION_TOGGLE_PAUSE = "com.example.running_remote.ACTION_TOGGLE_PAUSE"
        private const val ACTION_SPEED_DOWN = "com.example.running_remote.ACTION_SPEED_DOWN"
        private const val ACTION_SPEED_UP = "com.example.running_remote.ACTION_SPEED_UP"
        private const val ACTION_STOP_TREADMILL = "com.example.running_remote.ACTION_STOP_TREADMILL"

        private const val CUSTOM_SPEED_DOWN = "com.example.running_remote.CUSTOM_SPEED_DOWN"
        private const val CUSTOM_SPEED_UP = "com.example.running_remote.CUSTOM_SPEED_UP"
        private const val CUSTOM_STOP = "com.example.running_remote.CUSTOM_STOP"

        private fun hasBlePermissionForFgs(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        fun startOrUpdate(context: Context) {
            if (!hasBlePermissionForFgs(context)) return
            val intent = Intent(context, TreadmillForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun update(context: Context) {
            if (!hasBlePermissionForFgs(context)) return
            val intent = Intent(context, TreadmillForegroundService::class.java).apply {
                action = ACTION_UPDATE_ONLY
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, TreadmillForegroundService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                try {
                    context.stopService(Intent(context, TreadmillForegroundService::class.java))
                } catch (_: Exception) {
                }
            }
        }
    }
}
