package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.core.epg.ReadAhead
import com.biskyt.mytvplayer.data.db.EpgSourceEntity
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import okhttp3.OkHttpClient
import okhttp3.Request

/** The guides' files in [cacheDir]: each guide's download, packed, with its server's version tags, and how it is read. */
internal class GuideFiles(private val cacheDir: File) {
    fun source(id: Long) = File(cacheDir, "epg/source-$id.xml.gz")

    /** Present for a guide whose channels aren't all before its programmes: its channels are read from the whole file. */
    fun interleaved(id: Long) = File(cacheDir, "epg/source-$id.interleaved")

    /**
     * Downloads a source's file, saved gzipped (compressing it if the server sent plain XML). Returns the server's
     * version tags for it (for [meta]), or null when the server says it hasn't changed since the last download (then
     * the copy kept is used). [onProgress] gets the percentage done when the server gives the size.
     */
    fun download(s: EpgSourceEntity, client: OkHttpClient, onProgress: (Int) -> Unit): String? {
        val target = source(s.id)
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".part")
        val meta = meta(s.id)
        // The server's version tags for the copy kept, if it sent any (and the copy is still here, from this address).
        val lines = meta.takeIf { target.exists() && it.exists() }?.readLines().orEmpty()
        val (etag, modified) = lines.takeIf { it.firstOrNull() == s.url }.orEmpty()
            .map { it.ifEmpty { null } }.let { it.getOrNull(1) to it.getOrNull(2) }
        val request = Request.Builder().url(s.url).apply {
            etag?.let { header("If-None-Match", it) }
            modified?.let { header("If-Modified-Since", it) }
        }.build()
        val tags = client.newCall(request).execute().use { response ->
            if (response.code == HttpURLConnection.HTTP_NOT_MODIFIED) return null
            if (!response.isSuccessful) throw GuideError.server(response.code)
            val length = response.body!!.contentLength()
            val counted = CountingInputStream(response.body!!.byteStream(), length, onProgress)
            val body = BufferedInputStream(counted)
            body.mark(2)
            val gz = body.read() == 0x1f && body.read() == 0x8b
            body.reset()
            tmp.outputStream().use { out ->
                if (gz) {
                    body.copyTo(out)
                } else {
                    object : GZIPOutputStream(out, 64 * 1024) {
                        init {
                            def.setLevel(Deflater.BEST_SPEED)
                        }
                    }.use { body.copyTo(it) }
                }
            }
            "${s.url}\n${response.header("ETag").orEmpty()}\n${response.header("Last-Modified").orEmpty()}\n"
        }
        meta.delete()
        if (!tmp.renameTo(target)) throw GuideError.notSaved()
        return tags
    }

    /** The source's file, unpacked; [onProgress] (if given) gets the percentage of it read so far. */
    fun open(sourceId: Long, onProgress: ((Int) -> Unit)? = null): InputStream {
        val file = source(sourceId)
        val raw: InputStream = file.inputStream().let { if (onProgress != null) CountingInputStream(it, file.length(), onProgress) else it }
        // Unpacked on a thread of its own, ahead of what reads it, at an update's priority.
        return ReadAhead(GZIPInputStream(raw.buffered(64 * 1024), 64 * 1024), name = "guide-unpack-$sourceId") { UpdatePriority.lower() }
    }

    /** The address, then the server's version tags (ETag, Last-Modified), of the downloaded file: to ask next time whether it changed. */
    fun meta(id: Long) = File(cacheDir, "epg/source-$id.meta")
}
