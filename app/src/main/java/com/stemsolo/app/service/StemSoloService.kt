package com.stemsolo.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.stemsolo.app.MainActivity
import com.stemsolo.app.R
import com.stemsolo.app.audio.SeparatedStems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground service keeping audio playback and on-device stem separation alive with the screen
 * off, with full Android 7-16 notification shade + lockscreen media controls, tap-to-open
 * MainActivity, Bluetooth headset controls, Audio Focus, and becoming-noisy pause.
 */
class StemSoloService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var notificationManager: NotificationManager
    private lateinit var audioManager: AudioManager
    private var mediaSession: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus: Boolean = false
    private var noisyReceiverRegistered: Boolean = false

    private var lastIsPlaying: Boolean? = null
    private var lastTrackTitle: String? = null
    private var lastMixLabel: String? = null
    private var lastSeekRevision: Long = -1L
    private var lastProgressPercent: Int = -1
    private var lastProgressNotifyMs: Long = 0L
    private var lastWasProcessing: Boolean = false

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (StemSessionHolder.player.playbackState.value.isPlaying) {
                    StemSessionHolder.player.pause()
                }
            }
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                StemSessionHolder.player.pause()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        createNotificationChannels()
        setupMediaSession()
        observeSession()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_PLAY_PAUSE -> StemSessionHolder.player.togglePlayPause()
            ACTION_REWIND -> skipBy(-SKIP_MS)
            ACTION_FORWARD -> skipBy(SKIP_MS)
            ACTION_CANCEL_SEPARATION -> StemSessionHolder.requestCancelSeparation()
            ACTION_STOP -> {
                StemSessionHolder.player.pause()
                releaseAudioFocus()
                releaseWakeLock()
                stopForegroundCompat(removeNotification = true)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                syncNotificationNow(force = true)
            }
        }
        return START_NOT_STICKY
    }

    private fun skipBy(deltaMs: Long) {
        val cur = StemSessionHolder.player.playbackState.value
        val target = (cur.positionMs + deltaMs).coerceIn(0L, cur.durationMs)
        StemSessionHolder.player.seekToMs(target)
        pushPlaybackStateToMediaSession(cur.isPlaying, target)
    }

    private fun setupMediaSession() {
        val session = MediaSession(this, "StemSoloMediaSession")
        // Required on Android 13+ so tapping the SystemUI / lockscreen media player opens the app
        session.setSessionActivity(openAppPendingIntent())
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() {
                StemSessionHolder.player.play()
            }

            override fun onPause() {
                StemSessionHolder.player.pause()
            }

            override fun onRewind() {
                skipBy(-SKIP_MS)
            }

            override fun onFastForward() {
                skipBy(SKIP_MS)
            }

            override fun onSkipToPrevious() {
                if (!StemSessionHolder.requestSkipPrevious()) {
                    skipBy(-SKIP_MS)
                }
            }

            override fun onSkipToNext() {
                if (!StemSessionHolder.requestSkipNext()) {
                    skipBy(SKIP_MS)
                }
            }

            override fun onCustomAction(action: String, extras: Bundle?) {
                when (action) {
                    CUSTOM_REWIND -> skipBy(-SKIP_MS)
                    CUSTOM_FORWARD -> skipBy(SKIP_MS)
                    CUSTOM_STOP -> onStop()
                }
            }

            override fun onSeekTo(pos: Long) {
                StemSessionHolder.player.seekToMs(pos)
                pushPlaybackStateToMediaSession(
                    StemSessionHolder.player.playbackState.value.isPlaying,
                    pos
                )
            }

            override fun onStop() {
                StemSessionHolder.player.pause()
                releaseAudioFocus()
                stopForegroundCompat(removeNotification = true)
                stopSelf()
            }
        })
        session.isActive = true
        mediaSession = session
    }

    private fun observeSession() {
        serviceScope.launch {
            combine(
                StemSessionHolder.sessionState,
                StemSessionHolder.player.playbackState
            ) { session, playback ->
                session to playback
            }.collect { (session, playback) ->
                handleStateUpdate(session, playback.isPlaying, playback.positionMs, playback.durationMs)
            }
        }
    }

    private fun syncNotificationNow(force: Boolean) {
        val session = StemSessionHolder.sessionState.value
        val playback = StemSessionHolder.player.playbackState.value
        if (force) {
            lastIsPlaying = null
            lastTrackTitle = null
            lastProgressPercent = -1
        }
        handleStateUpdate(session, playback.isPlaying, playback.positionMs, playback.durationMs)
    }

    private fun handleStateUpdate(
        session: BackgroundSessionState,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long
    ) {
        if (session.isProcessing) {
            acquireWakeLock()
            unregisterNoisyReceiver()
            releaseAudioFocus()

            val pct = ((session.progress?.fraction ?: 0f) * 100f).toInt().coerceIn(0, 100)
            val now = SystemClock.elapsedRealtime()
            val shouldUpdate = !lastWasProcessing ||
                (pct != lastProgressPercent && (now - lastProgressNotifyMs >= 400L || pct >= 98))

            if (shouldUpdate) {
                lastWasProcessing = true
                lastProgressPercent = pct
                lastProgressNotifyMs = now
                lastIsPlaying = null

                val notif = buildSeparationNotification(
                    title = session.processingTitle ?: "Audio Track",
                    status = session.progress?.statusText ?: "Separating stems...",
                    percent = pct
                )
                startForegroundTyped(notif, isMediaPlayback = false)
            }
            return
        }

        releaseWakeLock()
        val stems = session.activeStems
        if (stems == null) {
            lastWasProcessing = false
            lastIsPlaying = null
            unregisterNoisyReceiver()
            releaseAudioFocus()
            stopForegroundCompat(removeNotification = true)
            stopSelf()
            return
        }

        val stateChanged = lastWasProcessing ||
            lastIsPlaying != isPlaying ||
            lastTrackTitle != stems.title ||
            lastMixLabel != session.activeMixLabel

        if (!stateChanged) {
            if (lastSeekRevision != session.seekRevision) {
                lastSeekRevision = session.seekRevision
                pushPlaybackStateToMediaSession(isPlaying, positionMs)
            }
            return
        }

        lastWasProcessing = false
        lastIsPlaying = isPlaying
        lastTrackTitle = stems.title
        lastMixLabel = session.activeMixLabel
        lastSeekRevision = session.seekRevision

        updateMediaMetadata(stems, session.activeMixLabel)
        pushPlaybackStateToMediaSession(isPlaying, positionMs)

        val notif = buildMediaNotification(stems, session.activeMixLabel, isPlaying)
        if (isPlaying) {
            requestAudioFocus()
            registerNoisyReceiver()
            startForegroundTyped(notif, isMediaPlayback = true)
        } else {
            unregisterNoisyReceiver()
            releaseAudioFocus()
            // Keep media card visible in notification shade / lockscreen for 1-tap resume
            stopForegroundCompat(removeNotification = false)
            try {
                notificationManager.notify(NOTIFICATION_ID, notif)
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to update paused media notification", e)
            }
        }
    }

    private fun updateMediaMetadata(stems: SeparatedStems, mixLabel: String) {
        val builder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, stems.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, mixLabel)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, "StemSolo")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, stems.durationMs)

        try {
            BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)?.let { art ->
                builder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
            }
        } catch (_: Throwable) {}

        mediaSession?.setMetadata(builder.build())
    }

    private fun pushPlaybackStateToMediaSession(
        isPlaying: Boolean = StemSessionHolder.player.playbackState.value.isPlaying,
        positionMs: Long = StemSessionHolder.player.playbackState.value.positionMs
    ) {
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_REWIND or
            PlaybackState.ACTION_FAST_FORWARD or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP

        val speed = if (isPlaying) StemSessionHolder.sessionState.value.playbackSpeed else 0.0f
        val state = PlaybackState.Builder()
            .setActions(actions)
            .addCustomAction(
                PlaybackState.CustomAction.Builder(CUSTOM_REWIND, "Rewind 10s", R.drawable.ic_notif_rewind).build()
            )
            .addCustomAction(
                PlaybackState.CustomAction.Builder(CUSTOM_FORWARD, "Forward 10s", R.drawable.ic_notif_forward).build()
            )
            .setState(
                if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                positionMs,
                speed,
                SystemClock.elapsedRealtime()
            )
            .build()
        mediaSession?.setPlaybackState(state)
    }

    private fun buildMediaNotification(
        stems: SeparatedStems,
        mixLabel: String,
        isPlaying: Boolean
    ): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_PLAYBACK)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val rewindAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_notif_rewind),
            "Rewind 10s",
            serviceActionPendingIntent(ACTION_REWIND, 101)
        ).build()

        val playPauseAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(
                this,
                if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
            ),
            if (isPlaying) "Pause" else "Play",
            serviceActionPendingIntent(ACTION_TOGGLE_PLAY_PAUSE, 102)
        ).build()

        val forwardAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_notif_forward),
            "Forward 10s",
            serviceActionPendingIntent(ACTION_FORWARD, 103)
        ).build()

        val stopAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_notif_close),
            "Close",
            serviceActionPendingIntent(ACTION_STOP, 104)
        ).build()

        val mediaStyle = Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
        mediaSession?.sessionToken?.let { mediaStyle.setMediaSession(it) }

        return builder
            .setSmallIcon(R.drawable.ic_notif_music)
            .setContentTitle(stems.title)
            .setContentText(mixLabel)
            .setSubText("StemSolo")
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setShowWhen(false)
            .setContentIntent(openAppPendingIntent())
            .setDeleteIntent(serviceActionPendingIntent(ACTION_STOP, 105))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .addAction(rewindAction)
            .addAction(playPauseAction)
            .addAction(forwardAction)
            .addAction(stopAction)
            .setStyle(mediaStyle)
            .build()
    }

    private fun buildSeparationNotification(
        title: String,
        status: String,
        percent: Int
    ): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_SEPARATION)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val cancelAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_notif_close),
            "Cancel",
            serviceActionPendingIntent(ACTION_CANCEL_SEPARATION, 201)
        ).build()

        return builder
            .setSmallIcon(R.drawable.ic_notif_music)
            .setContentTitle("Separating $title")
            .setContentText(status)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setProgress(100, percent, percent <= 0)
            .setContentIntent(openAppPendingIntent())
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(cancelAction)
            .build()
    }

    private fun startForegroundTyped(notification: Notification, isMediaPlayback: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val type = if (isMediaPlayback) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                }
                startForeground(NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "startForeground failed (isMediaPlayback=$isMediaPlayback)", e)
            try {
                notificationManager.notify(NOTIFICATION_ID, notification)
            } catch (inner: Throwable) {
                Log.e(TAG, "Fallback notify failed", inner)
            }
        }
    }

    private fun stopForegroundCompat(removeNotification: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(removeNotification)
        }
        if (removeNotification) {
            notificationManager.cancel(NOTIFICATION_ID)
        }
    }

    private fun requestAudioFocus() {
        if (hasAudioFocus) return
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        hasAudioFocus = granted
    }

    private fun releaseAudioFocus() {
        if (!hasAudioFocus) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusListener)
        }
        hasAudioFocus = false
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        ContextCompat.registerReceiver(this, becomingNoisyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        noisyReceiverRegistered = true
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        try {
            unregisterReceiver(becomingNoisyReceiver)
        } catch (_: Exception) {}
        noisyReceiverRegistered = false
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StemSolo:SeparationWakeLock").apply {
            setReferenceCounted(false)
            acquire(15 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, StemSoloService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        // IMPORTANCE_DEFAULT with sound disabled ensures status-bar icon + lockscreen media card
        // appear reliably across Pixel, Samsung OneUI, Xiaomi, and Oppo/Realme ROMs.
        val playbackChannel = NotificationChannel(
            CHANNEL_PLAYBACK,
            "Stem Playback Controls",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Media controls for isolated instrument & vocal playback"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        val separationChannel = NotificationChannel(
            CHANNEL_SEPARATION,
            "Background Separation",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Progress indicator while separating song stems on-device"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(playbackChannel)
        notificationManager.createNotificationChannel(separationChannel)
    }

    override fun onDestroy() {
        releaseWakeLock()
        unregisterNoisyReceiver()
        releaseAudioFocus()
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "StemSoloService"
        private const val NOTIFICATION_ID = 4102
        private const val CHANNEL_PLAYBACK = "stemsolo_playback_v2"
        private const val CHANNEL_SEPARATION = "stemsolo_separation_v2"
        private const val SKIP_MS = 10_000L

        private const val CUSTOM_REWIND = "com.stemsolo.app.custom.REWIND"
        private const val CUSTOM_FORWARD = "com.stemsolo.app.custom.FORWARD"
        private const val CUSTOM_STOP = "com.stemsolo.app.custom.STOP"

        const val ACTION_SYNC = "com.stemsolo.app.action.SYNC"
        const val ACTION_TOGGLE_PLAY_PAUSE = "com.stemsolo.app.action.TOGGLE_PLAY_PAUSE"
        const val ACTION_REWIND = "com.stemsolo.app.action.REWIND"
        const val ACTION_FORWARD = "com.stemsolo.app.action.FORWARD"
        const val ACTION_CANCEL_SEPARATION = "com.stemsolo.app.action.CANCEL_SEPARATION"
        const val ACTION_STOP = "com.stemsolo.app.action.STOP"

        fun startOrSync(context: Context) {
            val intent = Intent(context, StemSoloService::class.java).apply {
                action = ACTION_SYNC
            }
            val needsForeground = StemSessionHolder.sessionState.value.isProcessing ||
                StemSessionHolder.player.playbackState.value.isPlaying
            try {
                if (needsForeground) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to start StemSoloService", e)
            }
        }
    }
}
