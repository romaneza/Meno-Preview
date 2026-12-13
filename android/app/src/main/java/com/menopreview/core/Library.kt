package com.menopreview.core

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Where events go (the WebView on Android, a collector in tests). */
interface Sink {
    fun emit(event: String, payload: Map<String, Any?>)
    fun log(level: String, msg: String) = emit("log", mapOf("level" to level, "msg" to msg, "time" to System.currentTimeMillis()))
}

/** Image decoding/encoding is platform specific (Bitmap on Android, ImageIO in tests). */
interface ImageOps {
    /** Decode [jpeg], scale so the long edge is at most [maxEdge], apply EXIF [orientation], write JPEG to [out]. */
    fun makeThumbnail(jpeg: File, orientation: Int, out: File, maxEdge: Int)
}

class Photo(
    val id: Long,
    var name: String,
    val folder: String,
    var kind: Kind,
    var jpegPath: String? = null,
    var rawPath: String? = null,
    var otherPath: String? = null,
    var preview: String? = null,
    var thumb: String? = null,
    var size: Long = 0,
    var received: Long = System.currentTimeMillis(),
    var exif: ExifInfo = ExifInfo(),
    var version: Int = 0,
) {
    fun copy(): Photo = Photo(id, name, folder, kind, jpegPath, rawPath, otherPath, preview, thumb, size, received, exif.copy(), version)

    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id, "name" to name, "folder" to folder, "kind" to kind.js,
        "jpeg_path" to jpegPath, "raw_path" to rawPath, "other_path" to otherPath,
        "preview" to preview, "thumb" to thumb, "size" to size, "received" to received,
        "exif" to exif.toMap(), "version" to version,
    )
}

/**
 * The photo library for one session folder: receives "file finished" notifications from the FTP
 * server, waits until the file is really complete, builds previews/thumbnails and EXIF, pairs
 * RAW+JPEG shots and tells the UI.
 */
class Library(
    val root: File,
    private val cache: File,
    private val sink: Sink,
    private val images: ImageOps,
    /** Called once a photo file is complete (Android uses it to add the file to the gallery). */
    private val onSaved: (File) -> Unit = {},
) {
    private val photos = ArrayList<Photo>()
    private val nextId = AtomicLong(1)
    private val inflight = ConcurrentHashMap.newKeySet<String>()
    private val waiters = Executors.newCachedThreadPool { r -> Thread(r, "mp-wait").apply { isDaemon = true } }
    /** Single worker: serializes processing so RAW+JPEG partners pair up and order is preserved. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "mp-process").apply { isDaemon = true } }
    @Volatile private var closed = false

    init {
        File(cache, "thumbs").mkdirs()
        File(cache, "previews").mkdirs()
    }

    fun photos(): List<Photo> = synchronized(photos) { photos.map { it.copy() } }

    fun count(): Int = synchronized(photos) { photos.size }

    fun close() {
        closed = true
        waiters.shutdownNow()
        worker.shutdownNow()
    }

    /** Map an FTP-namespace path to a local file under the root. Rejects `..`. */
    fun localPath(ftpPath: String): File? {
        var f = root
        for (c in ftpPath.split('/', '\\')) {
            when (c) {
                "", "." -> {}
                ".." -> return null
                else -> f = File(f, c)
            }
        }
        return f
    }

    /** Called when the FTP server finished a STOR/APPE (or rename). [expected] = bytes received. */
    fun onFile(file: File, expected: Long?) {
        if (closed || file.absolutePath.startsWith(cache.absolutePath)) return
        val kind = Media.classify(file.name)
        if (kind == Kind.OTHER) {
            sink.log("info", "File diterima (bukan foto): ${file.name}")
            return
        }
        if (!inflight.add(file.absolutePath)) return
        waiters.execute {
            val ok = waitUntilComplete(file, kind, expected)
            if (!ok) {
                sink.log("warn", "Upload tidak lengkap / terputus: ${file.name}")
                inflight.remove(file.absolutePath)
                return@execute
            }
            worker.execute {
                try {
                    process(file, kind)
                    onSaved(file)
                } catch (e: Throwable) {
                    sink.log("error", "Gagal memproses ${file.name}: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    inflight.remove(file.absolutePath)
                }
            }
        }
    }

    /** Load photos already in the folder (newest [limit]), e.g. after restarting the app. */
    fun scanExisting(limit: Int) {
        worker.execute {
            val out = ArrayList<File>()
            walk(root, out, 0)
            out.sortBy { it.lastModified() }
            for (f in out.takeLast(limit)) {
                if (closed) return@execute
                try {
                    process(f, Media.classify(f.name))
                } catch (e: Throwable) {
                    sink.log("warn", "Gagal memuat ${f.name}: ${e.message}")
                }
            }
        }
    }

    private fun walk(dir: File, out: MutableList<File>, depth: Int) {
        if (depth > 6 || dir.absolutePath.startsWith(cache.absolutePath)) return
        val list = dir.listFiles() ?: return
        for (f in list) {
            if (f.name.startsWith(".")) continue
            if (f.isDirectory) walk(f, out, depth + 1)
            else if (Media.classify(f.name) != Kind.OTHER) out.add(f)
        }
    }

    private fun stemKey(name: String) = name.substringBeforeLast('.').lowercase()

    private fun process(file: File, kind: Kind) {
        val size = file.length()
        val data = Media.map(file)
        var previewSpan: Media.JpegSpan? = null
        if (kind == Kind.RAW || kind == Kind.HEIF) previewSpan = Media.extractLargestJpeg(data)
        val exif = Exif.fromFile(data) ?: ExifInfo()
        if (previewSpan != null) exif.mergeMissing(Exif.fromJpeg(data, previewSpan.start, previewSpan.end))
        val orientation = exif.orientation ?: 1
        val folder = file.parentFile?.let { p ->
            p.absolutePath.removePrefix(root.absolutePath).trim('/', '\\').replace('\\', '/')
        } ?: ""
        val key = stemKey(file.name)

        val existing = synchronized(photos) {
            photos.firstOrNull { it.folder == folder && stemKey(it.name) == key }?.copy()
        }
        val isNew = existing == null
        val photo = existing ?: Photo(nextId.getAndIncrement(), file.name, folder, kind, size = size)

        // A JPEG partner always wins as the display image.
        val jpegWins = kind == Kind.JPEG || photo.jpegPath == null
        when (kind) {
            Kind.JPEG -> photo.jpegPath = file.absolutePath
            Kind.RAW -> photo.rawPath = file.absolutePath
            else -> photo.otherPath = file.absolutePath
        }
        if (jpegWins) {
            photo.name = file.name
            photo.kind = kind
            photo.size = size
            exif.mergeMissing(photo.exif) // keep the partner's EXIF if this file has none
            photo.exif = exif
            var display: File? = null
            if (kind == Kind.JPEG) {
                display = file
            } else if (previewSpan != null) {
                // RAW preview: copy the embedded JPEG out and tag it with the RAW's orientation.
                val prev = File(cache, "previews/${photo.id}.jpg")
                prev.writeBytes(Media.withOrientation(Media.copyOut(data, previewSpan), orientation))
                display = prev
            }
            if (display != null) {
                photo.preview = display.absolutePath
                if (exif.width == null) {
                    // fall back to the size of the displayed JPEG
                    val span = if (kind == Kind.JPEG) Media.parseJpegAt(data, 0) else previewSpan
                    if (span != null) {
                        exif.width = span.width; exif.height = span.height
                    }
                }
                val thumb = File(cache, "thumbs/${photo.id}.jpg")
                try {
                    images.makeThumbnail(display, orientation, thumb, 400)
                    photo.thumb = thumb.absolutePath
                } catch (e: Throwable) {
                    sink.log("warn", "Thumbnail gagal untuk ${photo.name}: ${e.message}")
                }
            }
        } else if (photo.exif.isEmpty) {
            photo.exif = exif
        }
        photo.received = System.currentTimeMillis()
        photo.version += 1

        synchronized(photos) {
            val idx = photos.indexOfFirst { it.id == photo.id }
            if (idx >= 0) photos[idx] = photo else photos.add(photo)
        }
        sink.emit(if (isNew) "photo-added" else "photo-updated", photo.toMap())
    }

    /**
     * Wait until the file on disk is complete: size matches what the server reported, stops
     * changing, and (for JPEG) ends with the EOI marker. Gives up after ~15 s.
     */
    private fun waitUntilComplete(file: File, kind: Kind, expected: Long?): Boolean {
        var last = -1L
        var stable = 0
        repeat(60) {
            if (closed) return false
            if (file.exists()) {
                val sz = file.length()
                val bigEnough = sz > 0 && (expected == null || sz >= expected)
                if (sz == last && bigEnough) stable++ else stable = 0
                last = sz
                val need = if (expected != null) 1 else 2
                if (stable >= need && (kind != Kind.JPEG || Media.jpegLooksComplete(file))) return true
            }
            try {
                Thread.sleep(250)
            } catch (e: InterruptedException) {
                return false
            }
        }
        return false
    }
}
