package com.cloudtube.app.music

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import coil.imageLoader
import coil.request.ImageRequest
import com.cloudtube.app.App
import com.cloudtube.app.MusicPlayerActivity
import com.cloudtube.app.R
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.ui.PlayerNotificationManager

/** Mantém a música tocando em segundo plano, com controles na notificação. */
class MusicService : Service() {

    private var notificationManager: PlayerNotificationManager? = null
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        MusicPlayer.init(this)
        val pnm = PlayerNotificationManager.Builder(this, NOTIFICATION_ID, App.CHANNEL_MUSIC)
            .setSmallIconResourceId(R.drawable.ic_notification)
            .setMediaDescriptionAdapter(object : PlayerNotificationManager.MediaDescriptionAdapter {
                override fun getCurrentContentTitle(player: Player): CharSequence =
                    MusicPlayer.current.value?.title ?: "CloudTube"

                override fun getCurrentContentText(player: Player): CharSequence? =
                    MusicPlayer.current.value?.artist

                override fun createCurrentContentIntent(player: Player): PendingIntent =
                    openPlayerIntent()

                override fun getCurrentLargeIcon(
                    player: Player,
                    callback: PlayerNotificationManager.BitmapCallback
                ): Bitmap? {
                    val art = MusicPlayer.current.value?.artwork ?: return null
                    val request = ImageRequest.Builder(this@MusicService)
                        .data(art)
                        .allowHardware(false)
                        .target { drawable ->
                            (drawable as? BitmapDrawable)?.bitmap?.let { callback.onBitmap(it) }
                        }
                        .build()
                    imageLoader.enqueue(request)
                    return null
                }
            })
            .setNotificationListener(object : PlayerNotificationManager.NotificationListener {
                override fun onNotificationPosted(
                    notificationId: Int,
                    notification: Notification,
                    ongoing: Boolean
                ) {
                    if (ongoing) {
                        startInForeground(notification)
                    } else if (foreground) {
                        ServiceCompat.stopForeground(this@MusicService, ServiceCompat.STOP_FOREGROUND_DETACH)
                        foreground = false
                    }
                }

                override fun onNotificationCancelled(notificationId: Int, dismissedByUser: Boolean) {
                    MusicPlayer.stop()
                    stopSelf()
                }
            })
            .build()
        pnm.setUseFastForwardAction(false)
        pnm.setUseRewindAction(false)
        pnm.setUseNextActionInCompactView(true)
        pnm.setUsePreviousActionInCompactView(true)
        pnm.setPlayer(MusicPlayer.player)
        notificationManager = pnm
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Precisa entrar em primeiro plano logo (antes da música carregar)
        if (!foreground) {
            val placeholder = NotificationCompat.Builder(this, App.CHANNEL_MUSIC)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(MusicPlayer.current.value?.title ?: "CloudTube")
                .setContentText("Carregando música…")
                .setContentIntent(openPlayerIntent())
                .setOngoing(true)
                .build()
            startInForeground(placeholder)
        }
        return START_NOT_STICKY
    }

    private fun startInForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        foreground = true
    }

    private fun openPlayerIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MusicPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!MusicPlayer.playing.value) {
            MusicPlayer.stop()
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        notificationManager?.setPlayer(null)
        notificationManager = null
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 1001
    }
}
