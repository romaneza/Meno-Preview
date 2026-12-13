package com.menopreview.app

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.PowerManager
import com.menopreview.core.FtpConfig
import com.menopreview.core.FtpServer
import com.menopreview.core.Json
import com.menopreview.core.Library
import com.menopreview.core.NetInfo
import com.menopreview.core.Sink
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

data class AppSettings(
    val ftp: FtpConfig = FtpConfig(),
    val dateSubfolder: Boolean = true,
    val keepScreenOn: Boolean = true,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "port" to ftp.port, "username" to ftp.username, "password" to ftp.password,
        "passive_start" to ftp.passiveStart, "passive_end" to ftp.passiveEnd, "allow_active" to ftp.allowActive,
        "date_subfolder" to dateSubfolder, "keep_screen_on" to keepScreenOn,
    )

    companion object {
        fun fromMap(m: Map<*, *>): AppSettings {
            val d = AppSettings()
            fun int(k: String, def: Int) = (m[k] as? Number)?.toInt() ?: (m[k] as? String)?.toIntOrNull() ?: def
            fun str(k: String, def: String) = m[k] as? String ?: def
            fun bool(k: String, def: Boolean) = m[k] as? Boolean ?: def
            return AppSettings(
                FtpConfig(
                    port = int("port", d.ftp.port).coerceIn(1, 65535),
                    username = str("username", d.ftp.username).trim(),
                    password = str("password", d.ftp.password),
                    passiveStart = int("passive_start", d.ftp.passiveStart).coerceIn(1024, 65535),
                    passiveEnd = int("passive_end", d.ftp.passiveEnd).coerceIn(1024, 65535),
                    allowActive = bool("allow_active", d.ftp.allowActive),
                ),
                dateSubfolder = bool("date_subfolder", d.dateSubfolder),
                keepScreenOn = bool("keep_screen_on", d.keepScreenOn),
            )
        }
    }
}

/** App-wide state: settings, the FTP server and the photo library. Lives as long as the process. */
object Engine {
    lateinit var app: Context
        private set
    @Volatile var settings = AppSettings()
        private set
    private var server: FtpServer? = null
    private var library: Library? = null
    private var cacheDir: File? = null
    private val listeners = CopyOnWriteArrayList<(String, String) -> Unit>()
    private val recentLogs = ArrayDeque<Map<String, Any?>>()
    @Volatile var cameraConnected = false
        private set
    private val galleryUris = ConcurrentHashMap<String, Uri>()

    val running get() = server?.running == true

    @Synchronized
    fun init(ctx: Context) {
        if (this::app.isInitialized) return
        app = ctx.applicationContext
        val prefs = app.getSharedPreferences("menopreview", Context.MODE_PRIVATE)
        settings = try {
            prefs.getString("settings", null)?.let { AppSettings.fromMap(Json.decode(it) as Map<*, *>) } ?: AppSettings()
        } catch (e: Exception) {
            AppSettings()
        }
    }

    val sink = object : Sink {
        override fun emit(event: String, payload: Map<String, Any?>) {
            when (event) {
                "log" -> synchronized(recentLogs) {
                    recentLogs.addLast(payload)
                    while (recentLogs.size > 400) recentLogs.removeFirst()
                }
                "camera" -> {
                    cameraConnected = payload["connected"] == true
                    FtpService.instance?.updateNotification()
                }
                "photo-added" -> FtpService.instance?.updateNotification()
            }
            val json = Json.encode(payload)
            for (l in listeners) l(event, json)
        }
    }

    fun addListener(l: (String, String) -> Unit) = listeners.add(l)
    fun removeListener(l: (String, String) -> Unit) = listeners.remove(l)
    fun recentLogs(): List<Map<String, Any?>> = synchronized(recentLogs) { recentLogs.toList() }

    fun saveSettings(s: AppSettings) {
        settings = s
        app.getSharedPreferences("menopreview", Context.MODE_PRIVATE).edit()
            .putString("settings", Json.encode(s.toMap())).apply()
    }

    /** True when the user granted "All files access", so photos can go to Pictures/MenoPreview. */
    fun storageGranted(): Boolean = Environment.isExternalStorageManager()

    fun baseDir(): File =
        if (storageGranted()) File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "MenoPreview")
        else File(app.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: app.filesDir, "MenoPreview")

    private fun sessionRoot(): File {
        val base = baseDir()
        return if (settings.dateSubfolder) File(base, SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) else base
    }

    fun currentRoot(): File? = library?.root

    /** Folders the WebView may load images from. */
    fun allowedRoots(): List<File> = listOfNotNull(baseDir(), cacheDir, library?.root)

    @Synchronized
    fun startServer(): Map<String, Any?> {
        server?.stop()
        server = null
        val root = sessionRoot()
        if (!root.isDirectory && !root.mkdirs()) {
            throw IOException("Tidak bisa membuat folder ${root.absolutePath}. Beri izin akses file lalu coba lagi.")
        }
        // Keep the library if the folder did not change, so the filmstrip survives a restart.
        var lib = library
        if (lib == null || lib.root != root) {
            lib?.close()
            val base = File(app.cacheDir, "mp")
            base.listFiles()?.forEach { it.deleteRecursively() } // previews of earlier sessions
            val cache = File(base, System.currentTimeMillis().toString())
            cacheDir = cache
            val publicPics = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).absolutePath
            lib = Library(root, cache, sink, AndroidImages) { f ->
                if (f.absolutePath.startsWith(publicPics)) {
                    MediaScannerConnection.scanFile(app, arrayOf(f.absolutePath), null) { path, uri ->
                        if (uri != null) galleryUris[path] = uri
                    }
                }
            }
            lib.scanExisting(300)
            library = lib
        }
        val logFile = File(app.getExternalFilesDir(null) ?: app.filesDir, "menopreview-ftp-log.txt")
        if (logFile.length() > 5_000_000) logFile.delete()
        val srv = FtpServer(settings.ftp, root, lib, sink, logFile)
        srv.start()
        server = srv
        val ip = NetInfo.addresses().firstOrNull()?.ip ?: "(tidak ada jaringan)"
        sink.log("ok", "Server FTP berjalan di $ip port ${settings.ftp.port}. Folder: ${root.absolutePath}")
        if (!storageGranted()) {
            sink.log("warn", "Izin \"Akses semua file\" belum diberikan: foto disimpan di folder aplikasi, belum di Pictures/MenoPreview.")
        }
        app.startForegroundService(Intent(app, FtpService::class.java))
        return status()
    }

    @Synchronized
    fun stopServer(fromService: Boolean = false) {
        val s = server ?: return
        server = null
        s.stop()
        cameraConnected = false
        sink.log("info", "Server FTP dihentikan")
        sink.emit("server", mapOf("running" to false))
        if (!fromService) app.stopService(Intent(app, FtpService::class.java))
    }

    fun photos(): List<Map<String, Any?>> = library?.photos()?.map { it.toMap() } ?: emptyList()

    fun photoCount(): Int = library?.count() ?: 0

    fun galleryUri(path: String): Uri? = galleryUris[path]

    fun scanForGallery(path: String, done: (Uri?) -> Unit) {
        MediaScannerConnection.scanFile(app, arrayOf(path), null) { p, uri ->
            if (uri != null) galleryUris[p] = uri
            done(uri)
        }
    }

    fun status(): Map<String, Any?> {
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return mapOf(
            "platform" to "android",
            "running" to running,
            "port" to (server?.port ?: settings.ftp.port),
            "root" to (library?.root ?: sessionRoot()).absolutePath,
            "ips" to NetInfo.addresses().map { mapOf("name" to it.name, "ip" to it.ip, "label" to it.label) },
            "storage_granted" to storageGranted(),
            "battery_unrestricted" to pm.isIgnoringBatteryOptimizations(app.packageName),
            "notifications_enabled" to nm.areNotificationsEnabled(),
            "camera_connected" to cameraConnected,
            "photo_count" to photoCount(),
        )
    }
}
