package com.biskyt.mytvplayer.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageAddressTest {
    private val key1 = "a".repeat(88)
    private val key2 = "b".repeat(88)

    @Test
    fun `the key is taken out of the address`() {
        assertEquals("http://img.example/p/1.png", ImageAddress.withoutKey("http://img.example/p/1.png?k=$key1"))
        assertEquals("http://img.example/1.png?w=200", ImageAddress.withoutKey("http://img.example/1.png?k=$key1&w=200"))
        assertEquals("http://img.example/1.png?w=200#x", ImageAddress.withoutKey("http://img.example/1.png?w=200&k=$key1#x"))
    }

    @Test
    fun `other addresses stay the same`() {
        listOf(
            "http://img.example/1.png",
            "http://img.example/1.png?w=200",
            "http://img.example/1.png?k=12",
            "http://img.example/1.png?kk=$key1"
        ).forEach { assertEquals(it, ImageAddress.withoutKey(it)) }
    }

    @Test
    fun `an address with another key is the same without the key, another address is not`() {
        assertTrue(ImageAddress.sameWithoutKey("http://img.example/1.png?k=$key1", "http://img.example/1.png?k=$key2"))
        assertTrue(ImageAddress.sameWithoutKey(null, null))
        assertFalse(ImageAddress.sameWithoutKey("http://img.example/1.png?k=$key1", "http://img.example/2.png?k=$key1"))
        assertFalse(ImageAddress.sameWithoutKey("http://img.example/1.png?k=1", "http://img.example/1.png?k=2"))
        assertFalse(ImageAddress.sameWithoutKey(null, "http://img.example/1.png"))
    }
}
