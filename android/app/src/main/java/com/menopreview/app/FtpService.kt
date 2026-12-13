package com.menopreview.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.menopreview.core.NetInfo

/**
 * Foreground service that keeps the process (and so the FTP server) alive while the screen is off
 * or the app is in the background. Holds a WiFi lock and a partial wake lock while running.
 */
class FtpService : Service() {
    companion object {
        @Volatile var instance: FtpService? = null
            private set
        const val ACTION_STOP = "com.menopreview.app.STOP"
        private const val CHANNEL = "server"
        private const val NOTIF_ID = 1
    }

    private var wifiLocks = ArrayList<WifiManager.WifiLock>()
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Engine.init(this)
        instance = this
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL, "Server FTP", NotificationManager.IMPORTANCE_LOW)
        ch.description = "Tampil selama server FTP MenoPreview berjalan"
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Engine.stopServer(fromService = true)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        acquireLocks()
        if (!Engine.running) {
            // Restarted by the system after the process was killed: bring the server back.
            try {
                Engine.startServer()
            } catch (e: Exception) {
                Engine.sink.log("error", e.message ?: "Server gagal dimulai")
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wifiLocks.isEmpty()) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            // HIGH_PERF keeps WiFi awake with the screen off (no-op on Android 14+, where the
            // foreground service is enough); LOW_LATENCY helps while the app is on screen.
            val modes = if (Build.VERSION.SDK_INT >= 34) listOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
            else listOf(WifiManager.WIFI_MODE_FULL_HIGH_PERF, WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
            for (m in modes) {
                try {
                    wm.createWifiLock(m, "MenoPreview:wifi$m").apply { setReferenceCounted(false); acquire() }.also { wifiLocks.add(it) }
                } catch (_: Exception) {
                }
            }
        }
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MenoPreview:server").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        for (l in wifiLocks) try { if (l.isHeld) l.release() } catch (_: Exception) {}
        wifiLocks.clear()
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        wakeLock = null
    }

    fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try { nm.notify(NOTIF_ID, build()) } catch (_: Exception) {}
    }

    private fun build(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, FtpService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val ip = NetInfo.addresses().firstOrNull()?.ip ?: "tidak ada WiFi"
        val port = Engine.settings.ftp.port
        val n = Engine.photoCount()
        val cam = if (Engine.cameraConnected) "Kamera terhubung · " else ""
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_camera)
            .setContentTitle("Server FTP aktif · $ip : $port")
            .setContentText("$cam$n foto diterima")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Hentikan server", stop).build())
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    override fun onDestroy() {
        releaseLocks()
        instance = null
        if (Engine.running) Engine.stopServer(fromService = true)
        super.onDestroy()
    }
}
