package com.biskyt.mytvplayer.launcher

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The launcher's pictures come from the app's picture loader and its cache (its proxy, its User-Agent), and only those
 * of the app's own cards.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherImagesTest {
    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    /** A real picture: the loader decodes what it downloads, and keeps only what it can read. */
    private val poster = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(8, 12, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()

    @Before
    fun setUp() = runBlocking<Unit> {
        app.container.addHomeTv(provider)
        provider.images = { if (it == "poster.jpg") poster else null }
        Robolectric.setupContentProvider(LauncherImageProvider::class.java, LauncherImages.authority(app))
    }

    @After
    fun tearDown() {
        LauncherImages.clear(app)
        provider.close()
    }

    private fun read(uri: Uri) = app.contentResolver.openInputStream(uri)!!.use { it.readBytes() }

    @Test
    fun `a card's picture is downloaded once, then served from the app's picture cache`() {
        val url = provider.url + "art/poster.jpg"
        val uri = LauncherImages.publish(app, listOf(url)).getValue(url)
        assertEquals("content", uri.scheme)
        assertArrayEquals(poster, read(uri))
        assertEquals("one request", 1, provider.requests.count { it.contains("poster.jpg") })
        // Kept: no second request.
        assertArrayEquals(poster, read(uri))
        assertEquals(1, provider.requests.count { it.contains("poster.jpg") })
    }

    @Test
    fun `a picture that the app's screens showed already is not downloaded again`() {
        val url = provider.url + "art/poster.jpg"
        runBlocking { SingletonImageLoader.get(app).execute(ImageRequest.Builder(app).data(url).build()) }
        assertEquals(1, provider.requests.count { it.contains("poster.jpg") })
        val uri = LauncherImages.publish(app, listOf(url)).getValue(url)
        assertArrayEquals(poster, read(uri))
        assertEquals(1, provider.requests.count { it.contains("poster.jpg") })
    }

    @Test
    fun `a server's answer that is not a picture is not served`() {
        provider.images = { if (it == "poster.jpg") "<html>Not found</html>".toByteArray() else null }
        val url = provider.url + "art/poster.jpg"
        val uri = LauncherImages.publish(app, listOf(url)).getValue(url)
        assertThrows(FileNotFoundException::class.java) { read(uri) }
        // Nor when it is asked for again, and the server is not asked again soon.
        assertThrows(FileNotFoundException::class.java) { read(uri) }
        assertEquals(1, provider.requests.count { it.contains("poster.jpg") })
    }

    @Test
    fun `a picture is downloaded again some time after the server sent something else`() =
        downloadedAgainAfterErrorPage(System.currentTimeMillis() - LauncherImages.RETRY_MS)

    @Test
    fun `a picture is downloaded again when the clock was put back after the server sent something else`() =
        downloadedAgainAfterErrorPage(System.currentTimeMillis() + LauncherImages.RETRY_MS)

    /** The server sends an error page, then the picture; the cache's copy of the error page is dated [savedAt]. */
    private fun downloadedAgainAfterErrorPage(savedAt: Long) {
        var answers = 0
        provider.images = { if (it == "poster.jpg") (if (answers++ == 0) "<html>Busy</html>".toByteArray() else poster) else null }
        val url = provider.url + "art/poster.jpg"
        val uri = LauncherImages.publish(app, listOf(url)).getValue(url)
        assertThrows(FileNotFoundException::class.java) { read(uri) }
        SingletonImageLoader.get(app).diskCache!!.openSnapshot(url)!!.use { it.data.toFile().setLastModified(savedAt) }
        assertArrayEquals(poster, read(uri))
        assertEquals(2, provider.requests.count { it.contains("poster.jpg") })
    }

    @Test
    fun `the launcher's own copies from before are deleted`() {
        val old = File(app.cacheDir, "launcher-images").apply { mkdirs() }
        File(old, "0".repeat(32)).writeBytes(poster)
        LauncherImages.publish(app, emptyList())
        assertFalse(old.exists())
    }

    @Test
    fun `an address that is not a card's is not fetched`() {
        val stranger = Uri.parse("content://${LauncherImages.authority(app)}/${LauncherImages.keyOf(provider.url + "art/other.jpg")}")
        assertThrows(FileNotFoundException::class.java) { read(stranger) }
        // A card's picture, then no longer a card's.
        val url = provider.url + "art/poster.jpg"
        val uri = LauncherImages.publish(app, listOf(url)).getValue(url)
        LauncherImages.publish(app, emptyList())
        assertThrows(FileNotFoundException::class.java) { read(uri) }
        assertEquals(0, provider.requests.count { it.contains("other.jpg") || it.contains("poster.jpg") })
    }
}
