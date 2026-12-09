package com.biskyt.mytvplayer.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.edit
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The posters and logos on the launcher's cards, served by the app: the launcher does not fetch them itself (a playlist's
 * proxy and the app's User-Agent would be left out). A card has `content://<app>.launcherimages/<key>`. The picture comes
 * from the app's own picture cache, where its screens keep the same pictures; one that is not there is downloaded once by
 * the app's picture loader, which keeps it in that cache. Only the pictures of the app's own cards are served: a key that
 * the app did not give out finds nothing, so other apps cannot have it fetch addresses of their choice.
 */
object LauncherImages {
    private const val PREFS = "launcher_images"

    /**
     * The largest picture served: a poster or logo is far smaller. The picture cache has the whole file before this is
     * checked.
     */
    private const val MAX_BYTES = 4 * 1024 * 1024

    /** The size a downloaded picture is decoded to: the loader decodes what it downloads, and only the file is used. */
    private const val CHECK_PX = 16

    /** How long the launcher waits for a picture that is not in the cache. */
    private const val DOWNLOAD_MS = 30_000L

    /** How long what a server sent in place of a picture is kept before it is downloaded again. */
    internal const val RETRY_MS = 60 * 60_000L

    fun authority(context: Context) = "${context.packageName}.launcherimages"

    /** The cards' pictures, [urls], are the ones served from now on (the others are forgotten); their addresses by URL. */
    fun publish(context: Context, urls: Collection<String>): Map<String, Uri> {
        val keys = urls.associateWith(::keyOf)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Written again only when the pictures change: a card's position changes far more often.
        if (prefs.all.keys != keys.values.toSet()) {
            prefs.edit {
                clear()
                keys.forEach { (url, key) -> putString(key, url) }
            }
        }
        deleteOldCopies(context)
        return keys.mapValues { (_, key) -> Uri.Builder().scheme("content").authority(authority(context)).appendPath(key).build() }
    }

    /** No pictures served any more (the launcher rows turned off). */
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { clear() }
        deleteOldCopies(context)
    }

    /** The picture for [key], read only; null if the key is not a card's, or the picture can't be had. */
    internal fun open(context: Context, key: String): ParcelFileDescriptor? {
        val url = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return null
        val loader = SingletonImageLoader.get(context)
        return cached(loader, url) ?: run {
            // The cache's key is the address, as for the app's screens.
            val request = ImageRequest.Builder(context).data(url).memoryCachePolicy(CachePolicy.DISABLED).size(CHECK_PX).build()
            // The launcher waits for the answer: not longer than this.
            val result = runBlocking { withTimeoutOrNull(DOWNLOAD_MS) { loader.execute(request) } }
            if (result is SuccessResult) cached(loader, url) else null
        }
    }

    /**
     * [url]'s picture from the picture cache, or null. The file is opened while the cache holds it: it stays readable
     * after the cache replaces or removes it. What a server sent in place of the picture (an error page) is removed from
     * the cache after [RETRY_MS], so that it is downloaded again: the loader would read it from the cache, and fail, until
     * the cache drops it. Not sooner, as the launcher asks for its cards' pictures often. A file from the future (the clock
     * was put back, as on a TV before it sets its time) is downloaded again too.
     */
    private fun cached(loader: ImageLoader, url: String): ParcelFileDescriptor? {
        val cache = loader.diskCache ?: return null
        var retry = false
        val picture = cache.openSnapshot(url)?.use { s ->
            val file = s.data.toFile()
            when {
                !isPicture(file) -> null.also { retry = System.currentTimeMillis() - file.lastModified() !in 0 until RETRY_MS }
                file.length() <= MAX_BYTES -> ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                else -> null
            }
        }
        if (retry) cache.remove(url)
        return picture
    }

    /**
     * Whether [file] is a picture: the cache also keeps what a server sent in its place (an error page), which the loader
     * could not read. Only its size is read, not the picture.
     */
    private fun isPicture(file: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    /** Before 1.56.1, the launcher's pictures had a cache of their own: no longer used. */
    private fun deleteOldCopies(context: Context) {
        File(context.cacheDir, "launcher-images").takeIf { it.exists() }?.deleteRecursively()
    }

    internal fun keyOf(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(KEY_CHARS)

    internal fun isKey(s: String) = s.length == KEY_CHARS && s.all { it in '0'..'9' || it in 'a'..'f' }

    private const val KEY_CHARS = 32
}

/** Serves [LauncherImages] to the launcher. Turned off (in the manifest and by the app) while the rows are off. */
class LauncherImageProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read only")
        val ctx = context ?: throw FileNotFoundException()
        val key = uri.lastPathSegment?.takeIf(LauncherImages::isKey) ?: throw FileNotFoundException()
        return LauncherImages.open(ctx, key) ?: throw FileNotFoundException(key)
    }

    override fun getType(uri: Uri) = "image/*"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? =
        null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
}
