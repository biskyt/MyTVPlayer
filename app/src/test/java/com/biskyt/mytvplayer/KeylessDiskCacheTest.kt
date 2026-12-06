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

/** A picture saved on disk is found again when its address comes with a new key (see ImageAddress). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class KeylessDiskCacheTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val server = MockWebServer().apply { start() }

    @After
    fun tearDown() = server.shutdown()

    private suspend fun load(url: String) {
        val request = ImageRequest.Builder(app).data(url).memoryCachePolicy(CachePolicy.DISABLED).build()
        SingletonImageLoader.get(app).execute(request)
    }

    @Test
    fun `the same picture with a new key is not downloaded again`() = runBlocking {
        repeat(3) { server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(64) { 1 }))) }
        val picture = server.url("/p/poster.png").toString()

        load("$picture?k=${"a".repeat(88)}")
        load("$picture?k=${"b".repeat(88)}")
        assertEquals(1, server.requestCount)

        load(server.url("/p/other.png").toString() + "?k=${"a".repeat(88)}")
        assertEquals("another picture is downloaded", 2, server.requestCount)
    }
}
