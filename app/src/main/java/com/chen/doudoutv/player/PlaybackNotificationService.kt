package com.chen.doudoutv.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.chen.doudoutv.R
import com.chen.doudoutv.ui.player.phone.PhonePlayerActivity

/**
 * 后台播放期间与通知/画中画动作之间的桥：
 * 服务只负责通知展示，真正的播放控制落在当前播放页的 player 上。
 */
object PlaybackNotificationBridge {
    @Volatile
    var isActive: Boolean = false

    /** 切播放/暂停，返回切换后的播放状态 */
    @Volatile
    var onTogglePlay: (() -> Boolean)? = null

    /** 停止后台播放（暂停播放器并收掉通知） */
    @Volatile
    var onStopPlayback: (() -> Unit)? = null
}

/**
 * 后台播放前台服务：保证退到后台/锁屏后进程不被回收，并提供通知栏播放控制。
 * 仅由 [PhonePlayerActivity] 在后台播放开启且页面不可见时拉起；回到播放页即移除通知。
 */
class PlaybackNotificationService : Service() {

    private var title: String = "正在播放"
    private var mediaId: Long = 0L

    override fun onCreate() {
        super.onCreate()
        instance = this
        ensureChannel()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        PlaybackNotificationBridge.isActive = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                title = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: "正在播放"
                mediaId = intent.getLongExtra(EXTRA_MEDIA_ID, 0L)
                val playing = intent.getBooleanExtra(EXTRA_PLAYING, true)
                PlaybackNotificationBridge.isActive = true
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(playing),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    } else {
                        0
                    }
                )
            }
            ACTION_TOGGLE_PLAY -> {
                val playing = PlaybackNotificationBridge.onTogglePlay?.invoke() ?: false
                if (PlaybackNotificationBridge.isActive) {
                    notificationManager()?.notify(NOTIFICATION_ID, buildNotification(playing))
                }
            }
            ACTION_STOP_PLAYBACK -> {
                PlaybackNotificationBridge.onStopPlayback?.invoke()
                PlaybackNotificationBridge.isActive = false
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    /** 用户从最近任务划掉应用：后台播放一并停掉，不留幽灵音频 */
    override fun onTaskRemoved(rootIntent: Intent?) {
        PlaybackNotificationBridge.onStopPlayback?.invoke()
        PlaybackNotificationBridge.isActive = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    private fun notificationManager(): NotificationManager? =
        getSystemService(NotificationManager::class.java)

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = notificationManager() ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "后台播放",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "后台播放时的播放控制通知"
            setShowBadge(false)
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(playing: Boolean): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            PhonePlayerActivity.intent(this, mediaId).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PlaybackNotificationService::class.java).setAction(ACTION_TOGGLE_PLAY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, PlaybackNotificationService::class.java).setAction(ACTION_STOP_PLAYBACK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleLabel = if (playing) "暂停" else "播放"
        val toggleIcon = if (playing) R.drawable.doudou_ic_pause else R.drawable.doudou_ic_play
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.doudou_ic_notification)
            .setContentTitle(title)
            .setContentText(if (playing) "正在后台播放" else "已暂停")
            .setContentIntent(contentIntent)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(playing)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(toggleIcon, toggleLabel, toggleIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stopIntent)
            .setStyle(MediaStyle().setShowActionsInCompactView(0, 1))
            .build()
    }

    private fun updateNotification(newTitle: String, playing: Boolean) {
        title = newTitle
        if (!PlaybackNotificationBridge.isActive) return
        notificationManager()?.notify(NOTIFICATION_ID, buildNotification(playing))
    }

    companion object {
        const val ACTION_START = "com.chen.doudoutv.action.PLAYBACK_NOTIFICATION_START"
        const val ACTION_TOGGLE_PLAY = "com.chen.doudoutv.action.PLAYBACK_TOGGLE"
        const val ACTION_STOP_PLAYBACK = "com.chen.doudoutv.action.PLAYBACK_STOP"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_PLAYING = "playing"
        private const val EXTRA_MEDIA_ID = "media_id"
        private const val CHANNEL_ID = "playback_background"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        private var instance: PlaybackNotificationService? = null

        fun startIntent(context: Context, title: String, playing: Boolean, mediaId: Long): Intent =
            Intent(context, PlaybackNotificationService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_PLAYING, playing)
                .putExtra(EXTRA_MEDIA_ID, mediaId)

        /** 播放页可见时调用：只更新标题/播放态（服务未启动则忽略） */
        fun update(title: String, playing: Boolean) {
            instance?.updateNotification(title, playing)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PlaybackNotificationService::class.java))
        }
    }
}
