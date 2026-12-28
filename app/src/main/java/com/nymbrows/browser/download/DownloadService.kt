package com.nymbrows.browser.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.nymbrows.browser.MainActivity
import com.nymbrows.browser.core.MediaProbe

/** Foreground service that keeps media downloads running in the background and shows their progress. */
class DownloadService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var lastPost = 0L
    private var pendingPost = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DownloadEngine.init(this)
        channel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getLongExtra(EXTRA_PAUSE, -1L)?.takeIf { it > 0 }?.let { DownloadEngine.pause(it) }
        intent?.getLongExtra(EXTRA_CANCEL, -1L)?.takeIf { it > 0 }?.let { DownloadEngine.cancel(it) }
        val n = build()
        runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, n,
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        }
        DownloadEngine.onChange = { post() }
        DownloadEngine.schedule()
        main.postDelayed({ checkStop() }, 1500)
        return START_NOT_STICKY
    }

    /** POST_NOTIFICATIONS is a runtime permission from Android 13; below that notifications are always allowed. */
    private fun canNotify(): Boolean = Build.VERSION.SDK_INT < 33 ||
        androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun post() {
        val now = System.currentTimeMillis()
        if (now - lastPost < 700) {
            if (!pendingPost) { pendingPost = true; main.postDelayed({ pendingPost = false; post() }, 700) }
            return
        }
        lastPost = now
        if (DownloadEngine.activeCount == 0) { checkStop(); return }
        if (canNotify()) try { NotificationManagerCompat.from(this).notify(NOTIF_ID, build()) } catch (e: SecurityException) {} catch (e: RuntimeException) {}
    }

    private fun checkStop() {
        if (DownloadEngine.activeCount > 0) return
        val done = DownloadEngine.tasks.firstOrNull()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (canNotify() && done != null && done.state == DlState.DONE && System.currentTimeMillis() - done.created < 6 * 3600_000L) {
            try {
                NotificationManagerCompat.from(this).notify(DONE_ID, NotificationCompat.Builder(this, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(if (done.toPlaylist) "Saved to Playlist" else "Download complete")
                    .setContentText(done.fileName)
                    .setContentIntent(openApp())
                    .setAutoCancel(true).build())
            } catch (e: SecurityException) {} catch (e: RuntimeException) {}
        }
        DownloadEngine.onChange = null
        stopSelf()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, 0,
        Intent(this, MainActivity::class.java).setAction(ACTION_SHOW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun build(): android.app.Notification {
        val active = DownloadEngine.tasks.filter { it.active }
        val first = active.firstOrNull()
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setContentIntent(openApp())
        if (first == null) {
            b.setContentTitle("Preparing download…").setProgress(0, 0, true)
        } else {
            val f = first.fraction
            b.setContentTitle(if (active.size > 1) "${active.size} downloads · ${first.fileName}" else first.fileName)
            b.setContentText(buildString {
                if (f >= 0) append("${(f * 100).toInt()}% · ")
                append(MediaProbe.fmtSize(first.done).ifBlank { "0 B" })
                if (first.speed > 0) append(" · ${MediaProbe.fmtSize(first.speed)}/s")
            })
            if (f >= 0) b.setProgress(1000, (f * 1000).toInt(), false) else b.setProgress(0, 0, true)
            b.addAction(0, "Pause", PendingIntent.getService(this, 1, Intent(this, DownloadService::class.java).putExtra(EXTRA_PAUSE, first.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            b.addAction(0, "Cancel", PendingIntent.getService(this, 2, Intent(this, DownloadService::class.java).putExtra(EXTRA_CANCEL, first.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        return b.build()
    }

    companion object {
        const val CHANNEL = "nym_downloads"
        const val NOTIF_ID = 4101
        const val DONE_ID = 4102
        const val EXTRA_PAUSE = "pause"
        const val EXTRA_CANCEL = "cancel"
        const val ACTION_SHOW_DOWNLOADS = "com.nymbrows.SHOW_DOWNLOADS"

        fun channel(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 26) {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                if (nm.getNotificationChannel(CHANNEL) == null)
                    nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }
}
