package com.menopreview.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.BindException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class FtpConfig(
    /** Android does not allow ports below 1024 without root, so the default is 2121. */
    val port: Int = 2121,
    /** Empty username = accept any login (handy for testing). */
    val username: String = "camera",
    val password: String = "1234",
    val passiveStart: Int = 50000,
    val passiveEnd: Int = 50100,
    val allowActive: Boolean = true,
)

/**
 * Small, dependency-free FTP server (RFC 959 + the extensions cameras use), written for camera
 * uploads: plain FTP, passive and active mode, wildcard NLST (Canon checks whether a file exists
 * with `NLST /NAME*` before STOR), resume/append, rename.
 */
class FtpServer(
    private val cfg: FtpConfig,
    private val root: File,
    private val lib: Library,
    private val sink: Sink,
    private val logFile: File? = null,
) {
    private var server: ServerSocket? = null
    private val sessions = ConcurrentHashMap.newKeySet<Session>()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "ftp-session").apply { isDaemon = true } }
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "ftp-timer").apply { isDaemon = true } }
    private val pasvStart = minOf(cfg.passiveStart, cfg.passiveEnd)
    private val pasvEnd = maxOf(cfg.passiveStart, cfg.passiveEnd)
    private val nextPasv = AtomicInteger(0)
    private val loggedIn = AtomicInteger(0)
    @Volatile private var cameraConnected = false
    private var disconnectTask: ScheduledFuture<*>? = null
    private val logLock = Any()
    private val logWriter = logFile?.let {
        try {
            it.parentFile?.mkdirs()
            FileOutputStream(it, true).bufferedWriter()
        } catch (e: IOException) {
            null
        }
    }
    @Volatile var running = false
        private set
    val port get() = cfg.port
    val received = AtomicInteger(0)

    fun start() {
        val ss = ServerSocket()
        ss.reuseAddress = true
        try {
            ss.bind(InetSocketAddress(cfg.port), 50)
        } catch (e: BindException) {
            ss.close()
            val msg = e.message ?: ""
            throw IOException(
                if (msg.contains("EACCES") || msg.contains("ermission"))
                    "Tidak diizinkan memakai port ${cfg.port}. Android hanya boleh port di atas 1024, misalnya 2121."
                else "Port ${cfg.port} sudah dipakai aplikasi lain. Ganti port di Pengaturan.",
            )
        } catch (e: IOException) {
            ss.close()
            throw IOException("Gagal membuka port ${cfg.port}: ${e.message}")
        }
        server = ss
        running = true
        fileLog("--- server start, port ${cfg.port}, root ${root.absolutePath}")
        Thread({
            while (running) {
                val s = try {
                    ss.accept()
                } catch (e: IOException) {
                    break
                }
                val sess = Session(s)
                sessions.add(sess)
                try {
                    pool.execute(sess)
                } catch (e: Exception) {
                    sess.close()
                }
            }
        }, "ftp-accept").apply { isDaemon = true }.start()
    }

    fun stop() {
        running = false
        try { server?.close() } catch (_: IOException) {}
        for (s in sessions) s.close()
        sessions.clear()
        pool.shutdownNow()
        timer.shutdownNow()
        fileLog("--- server stop")
        synchronized(logLock) { try { logWriter?.close() } catch (_: IOException) {} }
        if (cameraConnected) {
            cameraConnected = false
            sink.emit("camera", mapOf("connected" to false))
        }
    }

    private fun fileLog(line: String) {
        val w = logWriter ?: return
        synchronized(logLock) {
            try {
                w.write(SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date()) + " " + line + "\n")
                w.flush()
            } catch (_: IOException) {
            }
        }
    }

    private fun protoLog(line: String) {
        fileLog(line)
        sink.log("ftp", line)
    }

    // ---- camera presence (debounced: the Canon R5 logs in and out every few seconds when idle) ----

    private fun onLogin(user: String, peer: String) {
        loggedIn.incrementAndGet()
        synchronized(this) {
            disconnectTask?.cancel(false)
            disconnectTask = null
            if (!cameraConnected) {
                cameraConnected = true
                sink.log("ok", "Kamera terhubung dari $peer (user \"$user\")")
                sink.emit("camera", mapOf("connected" to true, "user" to user, "peer" to peer))
            }
        }
    }

    private fun onLogout() {
        if (loggedIn.decrementAndGet() > 0) return
        synchronized(this) {
            disconnectTask?.cancel(false)
            disconnectTask = try {
                timer.schedule({
                    synchronized(this) {
                        if (loggedIn.get() <= 0 && cameraConnected) {
                            cameraConnected = false
                            sink.log("info", "Kamera tidak terhubung lagi")
                            sink.emit("camera", mapOf("connected" to false))
                        }
                    }
                }, 30, TimeUnit.SECONDS)
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun isThisDevice(a: InetAddress): Boolean {
        if (a.isLoopbackAddress) return true
        return try {
            NetworkInterface.getNetworkInterfaces()?.toList()?.any { nif ->
                nif.inetAddresses.toList().any { it == a }
            } ?: false
        } catch (e: Exception) {
            false
        }
    }

    private fun openPassive(bindAddr: InetAddress): ServerSocket? {
        val range = pasvEnd - pasvStart + 1
        repeat(range) {
            val p = pasvStart + Math.floorMod(nextPasv.getAndIncrement(), range)
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(bindAddr, p), 1)
                return ss
            } catch (_: IOException) {
            }
        }
        return null
    }

    private inner class Session(private val sock: Socket) : Runnable {
        private val peerAddr: InetAddress = sock.inetAddress
        private val peer: String = peerAddr.hostAddress ?: "?"
        private val input: InputStream = BufferedInputStream(sock.getInputStream())
        private val out: OutputStream = BufferedOutputStream(sock.getOutputStream())
        private var user: String? = null
        private var authed = false
        private var cwd = "/"
        private var pasv: ServerSocket? = null
        private var active: InetSocketAddress? = null
        private var rest = 0L
        private var renameFrom: File? = null
        @Volatile private var closed = false

        override fun run() {
            try {
                sock.soTimeout = 30 * 60 * 1000
                sock.tcpNoDelay = true
                fileLog("[$peer] connected")
                reply(220, "MenoPreview FTP ready")
                while (!closed) {
                    val line = readLine() ?: break
                    if (line.isBlank()) continue
                    if (!handle(line)) break
                }
            } catch (_: IOException) {
            } finally {
                close()
                sessions.remove(this)
                fileLog("[$peer] closed")
            }
        }

        fun close() {
            if (closed) return
            closed = true
            if (authed) {
                authed = false
                onLogout()
            }
            try { pasv?.close() } catch (_: IOException) {}
            try { sock.close() } catch (_: IOException) {}
        }

        private fun readLine(): String? {
            val buf = java.io.ByteArrayOutputStream(64)
            while (true) {
                val b = input.read()
                if (b < 0) return if (buf.size() == 0) null else buf.toString("UTF-8")
                if (b == '\n'.code) break
                if (buf.size() < 8192) buf.write(b)
            }
            return buf.toString("UTF-8").trimEnd('\r')
        }

        private fun reply(code: Int, msg: String) {
            send("$code $msg")
        }

        private fun send(line: String) {
            out.write((line + "\r\n").toByteArray(Charsets.UTF_8))
            out.flush()
            protoLog("← $line")
        }

        private fun virtualPath(arg: String): String {
            val parts = ArrayList<String>()
            val full = if (arg.startsWith("/") || arg.startsWith("\\")) arg else "$cwd/$arg"
            for (c in full.split('/', '\\')) {
                when (c) {
                    "", "." -> {}
                    ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                    else -> parts.add(c)
                }
            }
            return "/" + parts.joinToString("/")
        }

        private fun fileOf(vpath: String): File = if (vpath == "/") root else File(root, vpath.substring(1))

        /** Returns false when the session should end. */
        private fun handle(line: String): Boolean {
            val sp = line.indexOf(' ')
            val cmd = (if (sp < 0) line else line.substring(0, sp)).uppercase(Locale.US)
            val arg = if (sp < 0) "" else line.substring(sp + 1).trim()
            protoLog("→ " + (if (cmd == "PASS") "PASS ****" else line) + "  [$peer]")

            val open = setOf("USER", "PASS", "QUIT", "SYST", "FEAT", "OPTS", "NOOP", "HELP", "AUTH", "CLNT", "ACCT", "PBSZ", "PROT")
            if (!authed && cmd !in open) {
                reply(530, "Please login with USER and PASS")
                return true
            }
            when (cmd) {
                "USER" -> {
                    user = arg
                    authed = false
                    reply(331, "Password required for $arg")
                }
                "PASS" -> {
                    val u = user
                    if (u == null) {
                        reply(503, "Login with USER first")
                    } else if (cfg.username.isEmpty() || (u == cfg.username && arg == cfg.password)) {
                        if (!authed) {
                            authed = true
                            if (isThisDevice(peerAddr)) {
                                sink.log("warn", "Login dari $peer = HP INI sendiri (aplikasi FTP di HP ini), bukan dari kamera.")
                            }
                            onLogin(u, peer)
                        }
                        reply(230, "Login successful")
                    } else {
                        sink.log("warn", "Login ditolak dari $peer (user \"$u\"). Cek user/password di kamera.")
                        reply(530, "Login incorrect")
                    }
                }
                "ACCT" -> reply(202, "ACCT not needed")
                "QUIT" -> {
                    reply(221, "Goodbye")
                    return false
                }
                "SYST" -> reply(215, "UNIX Type: L8")
                "FEAT" -> {
                    send("211-Features:")
                    for (f in listOf("UTF8", "SIZE", "MDTM", "MFMT", "REST STREAM", "PASV", "EPSV", "EPRT", "MLST type*;size*;modify*;")) send(" $f")
                    send("211 End")
                }
                "OPTS" -> reply(200, "OK")
                "CLNT" -> reply(200, "OK")
                "NOOP" -> reply(200, "OK")
                "HELP" -> reply(214, "MenoPreview FTP")
                "AUTH" -> reply(502, "TLS not supported, use plain FTP")
                "PBSZ", "PROT" -> reply(503, "TLS not supported")
                "ALLO" -> reply(202, "No storage allocation necessary")
                "MODE" -> if (arg.equals("S", true)) reply(200, "Mode S") else reply(504, "Only stream mode")
                "STRU" -> if (arg.equals("F", true)) reply(200, "Structure F") else reply(504, "Only file structure")
                "TYPE" -> reply(200, "Type set to ${arg.uppercase(Locale.US)}")
                "PWD", "XPWD" -> reply(257, "\"${cwd.replace("\"", "\"\"")}\" is the current directory")
                "CWD", "XCWD" -> {
                    val v = virtualPath(arg.ifEmpty { "/" })
                    if (fileOf(v).isDirectory) {
                        cwd = v
                        reply(250, "Directory changed to $v")
                    } else reply(550, "No such directory")
                }
                "CDUP", "XCUP" -> {
                    cwd = virtualPath("..")
                    reply(250, "Directory changed to $cwd")
                }
                "MKD", "XMKD" -> {
                    val v = virtualPath(arg)
                    val f = fileOf(v)
                    if (f.isDirectory || f.mkdirs()) reply(257, "\"$v\" created") else reply(550, "Cannot create directory")
                }
                "RMD", "XRMD" -> {
                    val f = fileOf(virtualPath(arg))
                    if (f != root && f.isDirectory && f.delete()) reply(250, "Directory removed") else reply(550, "Cannot remove directory")
                }
                "DELE" -> {
                    val f = fileOf(virtualPath(arg))
                    if (f.isFile && f.delete()) reply(250, "File deleted") else reply(550, "Cannot delete file")
                }
                "SIZE" -> {
                    val f = fileOf(virtualPath(arg))
                    if (f.isFile) reply(213, f.length().toString()) else reply(550, "No such file")
                }
                "MDTM" -> {
                    val f = fileOf(virtualPath(arg))
                    if (f.exists()) reply(213, utcStamp(f.lastModified())) else reply(550, "No such file")
                }
                "MFMT" -> {
                    val sp2 = arg.indexOf(' ')
                    val f = if (sp2 > 0) fileOf(virtualPath(arg.substring(sp2 + 1).trim())) else null
                    val t = if (sp2 > 0) parseStamp(arg.substring(0, sp2)) else null
                    if (f != null && t != null && f.exists()) {
                        f.setLastModified(t)
                        reply(213, "Modify=${arg.substring(0, sp2)}; ${arg.substring(sp2 + 1).trim()}")
                    } else reply(550, "Cannot set time")
                }
                "SITE" -> reply(200, "SITE command ignored")
                "STAT" -> reply(211, "MenoPreview FTP status OK")
                "REST" -> {
                    rest = arg.toLongOrNull()?.coerceAtLeast(0) ?: 0
                    reply(350, "Restarting at $rest")
                }
                "ABOR" -> reply(226, "Abort OK")
                "RNFR" -> {
                    val f = fileOf(virtualPath(arg))
                    if (f.exists()) {
                        renameFrom = f
                        reply(350, "Ready for RNTO")
                    } else reply(550, "No such file")
                }
                "RNTO" -> {
                    val from = renameFrom
                    renameFrom = null
                    val to = fileOf(virtualPath(arg))
                    if (from == null) reply(503, "RNFR first")
                    else {
                        to.parentFile?.mkdirs()
                        if (to.exists() && to.isFile) to.delete()
                        if (from.renameTo(to)) {
                            reply(250, "Rename successful")
                            if (to.isFile) lib.onFile(to, null)
                        } else reply(550, "Rename failed")
                    }
                }
                "PASV" -> {
                    val local = sock.localAddress
                    val v4 = (local as? Inet4Address) ?: v4Mapped(local)
                    if (v4 == null) {
                        reply(425, "Use EPSV (IPv6)")
                    } else {
                        resetData()
                        val ss = openPassive(local)
                        if (ss == null) reply(425, "No passive port available")
                        else {
                            pasv = ss
                            val p = ss.localPort
                            val h = v4.hostAddress!!.replace('.', ',')
                            reply(227, "Entering Passive Mode ($h,${p shr 8},${p and 0xFF})")
                        }
                    }
                }
                "EPSV" -> {
                    if (arg.equals("ALL", true)) reply(200, "EPSV ALL ok")
                    else {
                        resetData()
                        val ss = openPassive(sock.localAddress)
                        if (ss == null) reply(425, "No passive port available")
                        else {
                            pasv = ss
                            reply(229, "Entering Extended Passive Mode (|||${ss.localPort}|)")
                        }
                    }
                }
                "PORT" -> {
                    if (!cfg.allowActive) reply(502, "Active mode disabled, use PASV")
                    else {
                        val n = arg.split(',').mapNotNull { it.trim().toIntOrNull() }
                        if (n.size != 6) reply(501, "Bad PORT")
                        else {
                            resetData()
                            active = InetSocketAddress("${n[0]}.${n[1]}.${n[2]}.${n[3]}", n[4] * 256 + n[5])
                            reply(200, "PORT command successful")
                        }
                    }
                }
                "EPRT" -> {
                    if (!cfg.allowActive) reply(502, "Active mode disabled, use EPSV")
                    else {
                        val d = arg.firstOrNull()
                        val parts = if (d == null) emptyList() else arg.split(d)
                        if (parts.size < 4 || parts[3].toIntOrNull() == null) reply(501, "Bad EPRT")
                        else {
                            resetData()
                            active = InetSocketAddress(parts[2], parts[3].toInt())
                            reply(200, "EPRT command successful")
                        }
                    }
                }
                "LIST", "NLST", "MLSD" -> list(cmd, arg)
                "MLST" -> {
                    val v = virtualPath(arg.ifEmpty { "." })
                    val f = fileOf(v)
                    if (!f.exists()) reply(550, "No such file")
                    else {
                        send("250-Listing $v")
                        send(" " + mlsFacts(f) + " " + v)
                        send("250 End")
                    }
                }
                "STOR", "APPE", "STOU" -> store(cmd, arg)
                "RETR" -> retrieve(arg)
                else -> reply(502, "Command not implemented")
            }
            return true
        }

        private fun v4Mapped(a: InetAddress): Inet4Address? {
            if (a is Inet6Address) {
                val b = a.address
                val mapped = b.size == 16 && (0 until 10).all { b[it].toInt() == 0 } && b[10].toInt() == -1 && b[11].toInt() == -1
                if (mapped) return InetAddress.getByAddress(b.copyOfRange(12, 16)) as Inet4Address
            }
            return null
        }

        private fun resetData() {
            try { pasv?.close() } catch (_: IOException) {}
            pasv = null
            active = null
        }

        private fun openData(): Socket? {
            val ss = pasv
            if (ss != null) {
                pasv = null
                return try {
                    ss.soTimeout = 20000
                    ss.accept()
                } catch (e: IOException) {
                    null
                } finally {
                    try { ss.close() } catch (_: IOException) {}
                }
            }
            val a = active ?: return null
            active = null
            return try {
                Socket().apply { connect(a, 10000) }
            } catch (e: IOException) {
                null
            }
        }

        private fun hasDataSetup() = pasv != null || active != null

        private fun list(cmd: String, rawArg: String) {
            // Strip "ls"-style flags (-la etc.)
            val arg = rawArg.split(' ').filterNot { it.startsWith("-") }.joinToString(" ").trim()
            val lines = ArrayList<String>()
            val wildcard = arg.substringAfterLast('/').let { it.contains('*') || it.contains('?') }
            if (wildcard) {
                // MenoPreview: cameras (Canon EOS) send `NLST /NAME*` to check whether a file exists.
                val pattern = arg.substringAfterLast('/')
                val prefix = if (arg.contains('/')) arg.substring(0, arg.lastIndexOf('/') + 1) else ""
                val dir = fileOf(virtualPath(prefix.ifEmpty { "." }))
                val matches = (dir.listFiles() ?: emptyArray()).filter { Media.globMatch(pattern, it.name) }.sortedBy { it.name }
                for (f in matches) lines.add(if (cmd == "NLST") prefix + f.name else entryLine(cmd, f))
            } else {
                val f = fileOf(virtualPath(arg.ifEmpty { "." }))
                if (!f.exists()) {
                    if (cmd == "NLST") {
                        // empty list (like most servers) rather than an error
                    } else {
                        reply(550, "No such file or directory")
                        return
                    }
                } else if (f.isFile) {
                    lines.add(if (cmd == "NLST") arg else entryLine(cmd, f))
                } else {
                    val kids = (f.listFiles() ?: emptyArray()).filterNot { it.name.startsWith(".") }.sortedBy { it.name }
                    for (k in kids) lines.add(if (cmd == "NLST") k.name else entryLine(cmd, k))
                }
            }
            if (!hasDataSetup()) {
                reply(425, "Use PORT or PASV first")
                return
            }
            reply(150, "Opening data connection for $cmd")
            val ds = openData()
            if (ds == null) {
                reply(425, "Cannot open data connection")
                return
            }
            try {
                ds.getOutputStream().use { o ->
                    val sb = StringBuilder()
                    for (l in lines) sb.append(l).append("\r\n")
                    o.write(sb.toString().toByteArray(Charsets.UTF_8))
                    o.flush()
                }
                reply(226, "Transfer complete")
            } catch (e: IOException) {
                reply(426, "Connection closed; transfer aborted")
            } finally {
                try { ds.close() } catch (_: IOException) {}
            }
        }

        private fun entryLine(cmd: String, f: File): String =
            if (cmd == "MLSD") mlsFacts(f) + " " + f.name else unixLine(f)

        private fun unixLine(f: File): String {
            val t = f.lastModified()
            val sixMonths = 180L * 24 * 3600 * 1000
            val fmt = if (Math.abs(System.currentTimeMillis() - t) < sixMonths) "MMM dd HH:mm" else "MMM dd  yyyy"
            val date = SimpleDateFormat(fmt, Locale.US).format(Date(t))
            val perm = if (f.isDirectory) "drwxr-xr-x" else "-rw-r--r--"
            val size = if (f.isDirectory) 4096 else f.length()
            return "$perm 1 camera camera ${size.toString().padStart(12)} $date ${f.name}"
        }

        private fun mlsFacts(f: File): String =
            if (f.isDirectory) "type=dir;modify=${utcStamp(f.lastModified())};"
            else "type=file;size=${f.length()};modify=${utcStamp(f.lastModified())};"

        private fun store(cmd: String, arg: String) {
            val vpath = if (cmd == "STOU") {
                virtualPath(arg.ifEmpty { "upload-${System.currentTimeMillis()}" }).let { v ->
                    var cand = v
                    var k = 1
                    while (fileOf(cand).exists()) cand = "$v.${k++}"
                    cand
                }
            } else virtualPath(arg)
            val f = fileOf(vpath)
            if (vpath == "/" || f.isDirectory) {
                reply(550, "Not a file")
                return
            }
            if (!hasDataSetup()) {
                reply(425, "Use PORT or PASV first")
                return
            }
            f.parentFile?.mkdirs()
            val append = cmd == "APPE"
            val offset = rest
            rest = 0
            val sinkOut: OutputStream = try {
                when {
                    append -> FileOutputStream(f, true)
                    offset > 0 -> {
                        val raf = RandomAccessFile(f, "rw")
                        raf.setLength(offset)
                        raf.seek(offset)
                        object : OutputStream() {
                            override fun write(b: Int) = raf.write(b)
                            override fun write(b: ByteArray, off: Int, len: Int) = raf.write(b, off, len)
                            override fun close() = raf.close()
                        }
                    }
                    else -> FileOutputStream(f)
                }
            } catch (e: IOException) {
                reply(550, "Cannot write file: ${e.message}")
                sink.log("error", "Tidak bisa menulis ${f.name}: ${e.message}")
                return
            }
            reply(150, "Opening data connection for ${f.name}")
            val ds = openData()
            if (ds == null) {
                try { sinkOut.close() } catch (_: IOException) {}
                reply(425, "Cannot open data connection")
                return
            }
            var bytes = 0L
            var ok = false
            val started = System.currentTimeMillis()
            try {
                ds.soTimeout = 60000
                ds.receiveBufferSize = 512 * 1024
                val inp = ds.getInputStream()
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    sinkOut.write(buf, 0, n)
                    bytes += n
                }
                sinkOut.flush()
                ok = true
            } catch (e: IOException) {
                fileLog("[$peer] STOR ${f.name} failed after $bytes bytes: ${e.message}")
            } finally {
                try { sinkOut.close() } catch (_: IOException) { ok = false }
                try { ds.close() } catch (_: IOException) {}
            }
            if (ok) {
                val secs = (System.currentTimeMillis() - started).coerceAtLeast(1) / 1000.0
                reply(226, "Transfer complete")
                sink.log("info", String.format(Locale.US, "Diterima %s (%.1f MB, %.1f MB/s)", f.name, bytes / 1048576.0, bytes / 1048576.0 / secs))
                received.incrementAndGet()
                lib.onFile(f, if (append || offset > 0) null else bytes)
            } else {
                reply(426, "Connection closed; transfer aborted")
                sink.log("warn", "Upload terputus: ${f.name} (${bytes / 1024} KB diterima)")
            }
        }

        private fun retrieve(arg: String) {
            val f = fileOf(virtualPath(arg))
            if (!f.isFile) {
                reply(550, "No such file")
                return
            }
            if (!hasDataSetup()) {
                reply(425, "Use PORT or PASV first")
                return
            }
            val offset = rest
            rest = 0
            reply(150, "Opening data connection for ${f.name}")
            val ds = openData()
            if (ds == null) {
                reply(425, "Cannot open data connection")
                return
            }
            try {
                FileInputStream(f).use { fin ->
                    if (offset > 0) fin.skip(offset)
                    ds.getOutputStream().use { o -> fin.copyTo(o, 256 * 1024) }
                }
                reply(226, "Transfer complete")
            } catch (e: IOException) {
                reply(426, "Transfer aborted")
            } finally {
                try { ds.close() } catch (_: IOException) {}
            }
        }
    }

    companion object {
        fun utcStamp(t: Long): String = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(t))

        fun parseStamp(s: String): Long? = try {
            SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                .parse(s.take(14))?.time
        } catch (e: Exception) {
            null
        }
    }
}

/** IPv4 addresses of this device that a camera could reach, with a friendly label. */
object NetInfo {
    data class Addr(val name: String, val ip: String, val label: String)

    fun addresses(): List<Addr> {
        val out = ArrayList<Addr>()
        try {
            val ifs = NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList()
            for (nif in ifs) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name ?: continue
                // Mobile data / VPN / virtual interfaces are not reachable by the camera.
                if (listOf("rmnet", "ccmni", "pdp", "tun", "dummy", "ppp", "ipsec", "clat", "v4-", "ims", "r_rmnet", "seth").any { name.startsWith(it) }) continue
                for (a in nif.inetAddresses.toList()) {
                    if (a !is Inet4Address || a.isLoopbackAddress || a.isLinkLocalAddress) continue
                    out.add(Addr(name, a.hostAddress ?: continue, label(name, a)))
                }
            }
        } catch (_: SocketException) {
        }
        val order = listOf("Hotspot", "WiFi", "LAN", "USB")
        return out.sortedBy { a -> order.indexOfFirst { a.label.startsWith(it) }.let { if (it < 0) 99 else it } }
    }

    private fun label(name: String, a: Inet4Address): String {
        return when {
            name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap") -> "Hotspot"
            name == "wlan0" -> "WiFi"
            name.startsWith("wlan") -> "Hotspot"
            name.startsWith("p2p") -> "WiFi Direct"
            name.startsWith("eth") -> "LAN"
            name.startsWith("rndis") || name.startsWith("usb") || name.startsWith("ncm") -> "USB tethering"
            else -> name
        }
    }
}
