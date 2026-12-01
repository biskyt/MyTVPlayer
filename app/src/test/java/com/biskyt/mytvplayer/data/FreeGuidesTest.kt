package com.biskyt.mytvplayer.data

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeGuidesTest {
    @Test
    fun `the TV's country comes first, the rest by name, with iptv-epg addresses`() {
        val uk = FreeGuides.all(Locale.UK, Locale.UK)
        assertEquals("gb", uk.first().code)
        assertEquals("https://iptv-epg.org/files/epg-gb.xml.gz", uk.first().url)
        assertEquals("United Kingdom (iptv-epg.org)", uk.first().sourceName)
        val rest = uk.drop(1).map { it.country }
        assertEquals(rest.sorted(), rest)
        assertEquals("us", FreeGuides.all(Locale.US, Locale.UK).first().code)
        // No guide for the TV's country: alphabetical.
        assertTrue(FreeGuides.all(Locale.Builder().setRegion("AQ").build(), Locale.UK).first().code == "al")
    }

    @Test
    fun `a free guide's address gives its country, and another guide's none`() {
        assertEquals("gb", FreeGuides.countryOf("https://iptv-epg.org/files/epg-gb.xml.gz"))
        assertEquals("us", FreeGuides.countryOf("https://iptv-epg.org/files/epg-us.xml.gz"))
        assertEquals(null, FreeGuides.countryOf("https://iptv-epg.org/files/epg-xx.xml.gz"))
        assertEquals(null, FreeGuides.countryOf("http://provider.example/xmltv.php?username=me"))
    }
}
