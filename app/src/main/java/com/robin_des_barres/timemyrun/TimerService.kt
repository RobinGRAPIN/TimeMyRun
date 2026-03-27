package com.robin_des_barres.timemyrun

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "TimerService"

class TimerService : Service() {

    companion object {
        const val ACTION_PAUSE = "com.robin_des_barres.timemyrun.PAUSE"
        const val ACTION_RESUME = "com.robin_des_barres.timemyrun.RESUME"
        const val ACTION_STOP = "com.robin_des_barres.timemyrun.STOP"
    }

    private var exoPlayer: ExoPlayer? = null
    private val binder = TimerBinder()
    private var timerJob: Job? = null

    private val _elapsedTimeMillis = MutableStateFlow(0L)
    val elapsedTimeMillis = _elapsedTimeMillis.asStateFlow()

    private val _durationMillis = MutableStateFlow(0L)
    val durationMillis = _durationMillis.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning = _isRunning.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused = _isPaused.asStateFlow()

    private val activeAdditionalPlayers = mutableListOf<ExoPlayer>()
    private var currentAdditionalSounds: List<AdditionalSound> = emptyList()
    private val triggeredSoundIds = mutableSetOf<String>()

    inner class TimerBinder : Binder() {
        fun getService(): TimerService = this@TimerService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        exoPlayer = ExoPlayer.Builder(this).build()
        exoPlayer?.volume = 0.33f
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> pauseTimer()
            ACTION_RESUME -> resumeTimer()
            ACTION_STOP -> stopTimerPlayback()
        }
        return START_NOT_STICKY
    }

    fun startTimer(timerId: Int, durationMillis: Long, musicUri: String?, startTimeMillis: Long = 0, additionalSounds: List<AdditionalSound> = emptyList()) {
        resetTimerState()
        _durationMillis.value = durationMillis
        _elapsedTimeMillis.value = 0L
        _isRunning.value = true
        _isPaused.value = false
        currentAdditionalSounds = additionalSounds
        triggeredSoundIds.clear()

        musicUri?.let {
            try {
                val mediaItem = MediaItem.fromUri(Uri.parse(it))
                exoPlayer?.setMediaItem(mediaItem)
                exoPlayer?.seekTo(startTimeMillis)
                exoPlayer?.prepare()
                exoPlayer?.play()
            } catch (e: Exception) {
                Log.e(TAG, "Error starting main music: $it", e)
            }
        }

        val notification = createNotification("Timer running...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(1, notification)
        }

        startTimerJob()
    }

    private fun resetTimerState() {
        timerJob?.cancel()
        timerJob = null
        exoPlayer?.stop()
        activeAdditionalPlayers.forEach {
            it.stop()
            it.release()
        }
        activeAdditionalPlayers.clear()
    }

    private fun startTimerJob() {
        timerJob?.cancel()
        timerJob = CoroutineScope(Dispatchers.Main).launch {
            val jobStartTime = System.currentTimeMillis()
            val initialElapsed = _elapsedTimeMillis.value
            while (isActive) {
                val elapsed = initialElapsed + (System.currentTimeMillis() - jobStartTime)
                _elapsedTimeMillis.value = elapsed

                currentAdditionalSounds.forEach { sound ->
                    if (elapsed >= sound.triggerTimeMillis && !triggeredSoundIds.contains(sound.id)) {
                        triggeredSoundIds.add(sound.id)
                        playAdditionalSound(sound)
                    }
                }

                if (elapsed >= _durationMillis.value) {
                    stopTimerPlayback()
                    break
                }
                delay(50)
            }
        }
    }

    fun pauseTimer() {
        if (!_isRunning.value || _isPaused.value) return
        _isPaused.value = true
        timerJob?.cancel()
        exoPlayer?.pause()
        activeAdditionalPlayers.forEach { it.pause() }
        updateNotification()
    }

    fun resumeTimer() {
        if (!_isRunning.value || !_isPaused.value) return
        _isPaused.value = false
        exoPlayer?.play()
        activeAdditionalPlayers.forEach { it.play() }
        startTimerJob()
        updateNotification()
    }

    private fun playAdditionalSound(sound: AdditionalSound) {
        val player = ExoPlayer.Builder(this).build()
        player.volume = 1.0f
        try {
            val mediaItem = MediaItem.fromUri(Uri.parse(sound.uri))
            player.setMediaItem(mediaItem)
            player.prepare()
            player.play()
            activeAdditionalPlayers.add(player)

            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        player.release()
                        activeAdditionalPlayers.remove(player)
                    }
                }
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    Log.e(TAG, "Error playing additional sound: ${sound.uri}", error)
                    player.release()
                    activeAdditionalPlayers.remove(player)
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "Exception playing additional sound: ${sound.uri}", e)
            player.release()
        }
    }

    fun stopTimerPlayback() {
        resetTimerState()
        _isRunning.value = false
        _isPaused.value = false
        _elapsedTimeMillis.value = 0L
        currentAdditionalSounds = emptyList()
        triggeredSoundIds.clear()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(1)
        
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "timer_channel",
                "Timer Service Channel",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification() {
        val notification = createNotification(if (_isPaused.value) "Timer paused" else "Timer running...")
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(1, notification)
    }

    private fun createNotification(content: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val pauseIntent = Intent(this, TimerService::class.java).apply { action = ACTION_PAUSE }
        val pausePendingIntent = PendingIntent.getService(this, 1, pauseIntent, PendingIntent.FLAG_IMMUTABLE)

        val resumeIntent = Intent(this, TimerService::class.java).apply { action = ACTION_RESUME }
        val resumePendingIntent = PendingIntent.getService(this, 2, resumeIntent, PendingIntent.FLAG_IMMUTABLE)

        val stopIntent = Intent(this, TimerService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(this, 3, stopIntent, PendingIntent.FLAG_IMMUTABLE)

        val builder = NotificationCompat.Builder(this, "timer_channel")
            .setContentTitle("TimeMyRun")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)

        if (_isPaused.value) {
            builder.addAction(android.R.drawable.ic_media_play, "Resume", resumePendingIntent)
        } else {
            builder.addAction(android.R.drawable.ic_media_pause, "Pause", pausePendingIntent)
        }
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            builder.setCategory(Notification.CATEGORY_SERVICE)
        }

        return builder.build()
    }

    override fun onDestroy() {
        exoPlayer?.release()
        exoPlayer = null
        activeAdditionalPlayers.forEach { it.release() }
        super.onDestroy()
    }
}
