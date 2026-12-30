package ee.iptv.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.media.MediaMetadata
import android.os.Build
import android.os.IBinder

/**
 * Keeps the sound going with the screen off or the app minimised, and puts the channel
 * buttons into the notification shade and on the lock screen. The player itself stays
 * in PlayerActivity, which listens through [control].
 */
class Background : Service() {
    companion object {
        var control: ((String) -> Unit)? = null
        private var running: Background? = null
        private var title = "IPTV"
        private var playing = true

        fun start(c: Context) {
            val i = Intent(c, Background::class.java)
            runCatching { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) }
        }

        fun show(name: String, on: Boolean) {
            title = name
            playing = on
            running?.refresh()
        }

        fun stop(c: Context) { c.stopService(Intent(c, Background::class.java)) }
    }

    private var session: MediaSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = this
        session = MediaSession(this, "iptv").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { control?.invoke("play") }
                override fun onPause() { control?.invoke("pause") }
                override fun onSkipToNext() { control?.invoke("next") }
                override fun onSkipToPrevious() { control?.invoke("prev") }
                override fun onStop() { control?.invoke("stop") }
            })
            isActive = true
        }
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("play", "Воспроизведение", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        val n = build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(1, n)
        val action = intent?.action
        if (action != null) control?.invoke(action)
        if (control == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun refresh() { getSystemService(NotificationManager::class.java).notify(1, build()) }

    private fun build(): Notification {
        session?.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).build())
        session?.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build())
        val open = PendingIntent.getActivity(this, 0, Intent(this, PlayerActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        fun action(icon: Int, label: String, name: String) = Notification.Action.Builder(icon, label,
            PendingIntent.getService(this, name.hashCode(), Intent(this, Background::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)).build()
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "play") else Notification.Builder(this)
        return b.setSmallIcon(R.drawable.ic_tv).setContentTitle(title).setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(playing)
            .addAction(action(android.R.drawable.ic_media_previous, "Назад", "prev"))
            .addAction(if (playing) action(android.R.drawable.ic_media_pause, "Пауза", "pause")
                else action(android.R.drawable.ic_media_play, "Играть", "play"))
            .addAction(action(android.R.drawable.ic_media_next, "Вперёд", "next"))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Стоп", "stop"))
            .setStyle(Notification.MediaStyle().setMediaSession(session!!.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        control?.invoke("stop")
        stopSelf()
    }

    override fun onDestroy() {
        running = null
        session?.release()
        session = null
        super.onDestroy()
    }
}
