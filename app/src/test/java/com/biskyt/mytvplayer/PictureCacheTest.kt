package com.biskyt.mytvplayer

import androidx.test.core.app.ApplicationProvider
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.biskyt.mytvplayer.testutil.TestApp
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The image cache uses the whole address. With some providers, only the key tells the pictures apart (see
 * ImageAddress): in 1.55.1 and 1.55.2 the cache left the key out, and every logo and poster showed the same picture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class PictureCacheTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val server = MockWebServer().apply { start() }

    @After
    fun tearDown() = server.shutdown()

    private suspend fun load(url: String) {
        val request = ImageRequest.Builder(app).data(url).memoryCachePolicy(CachePolicy.DISABLED).build()
        SingletonImageLoader.get(app).execute(request)
    }

    @Test
    fun `addresses that differ only in their key are different pictures`() = runBlocking {
        repeat(3) { server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(64) { 1 }))) }
        val logo = server.url("/channel-logo.php").toString()
        val first = "$logo?k=${"a".repeat(88)}"

        load(first)
        load("$logo?k=${"b".repeat(88)}")
        assertEquals("each key is downloaded", 2, server.requestCount)

        load(first)
        assertEquals("a picture saved already is not downloaded again", 2, server.requestCount)
    }
}
