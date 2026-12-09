package com.biskyt.mytvplayer.core.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Names and categories as the owner's provider writes them (the owner's snapshot, 2026-12-09). */
class ShortChannelNamesTest {
    private fun short(name: String, category: String) = ShortChannelNames.Names { category }.of(name, "1")

    @Test
    fun `a prefix that the category says already is taken out`() {
        assertEquals("ALTITUDE SPORTS 2 [720p]", short("USA: ALTITUDE SPORTS 2 [720p]", "USA: SPORTS NETWORK [1080p]"))
        assertEquals("ABC7 NEW YORK  [1080p]", short("PRIME: ABC7 NEW YORK  [1080p]", "USA: PRIME [1080p]"))
        assertEquals("BOSTON, MA WBTS-CD NBC 10 [720p]", short("TV: BOSTON, MA WBTS-CD NBC 10 [720p]", "USA: TV    [1080p]"))
        // Two prefixes, both in the category.
        assertEquals("ABC7", short("USA: PRIME: ABC7", "USA: PRIME [1080p]"))
        // The country in another form: "UK" for "GB", 3 letters for 2.
        assertEquals("BBC ONE", short("GB: BBC ONE", "UK: ENTERTAINMENT"))
        assertEquals("TSN 1", short("CA: TSN 1", "CAN: SPORTS"))
        // A tag at the start that the category has.
        assertEquals("ALIAS", short("[24/7 O-D] ALIAS", "UK: [24/7 O-D] MOVIES AND SERIES [1080p]"))
        assertEquals("Film 1", short("[Cinéma] Film 1", "FR: [CINÉMA]"))
    }

    @Test
    fun `a colon left at the start is taken out`() {
        assertEquals("Tv2Play DK 11 [1080p]", short(":Tv2Play DK 11 [1080p]", "DK: TV2 PLAY [PPV EVENTS] [1080p]"))
        assertEquals("Fubo US 17", short(" : Fubo US 17", "USA: FUBO"))
        // Also in a category that the list of categories does not have.
        assertEquals("Fubo US 17", ShortChannelNames.Names { null }.of(":Fubo US 17", "9"))
    }

    @Test
    fun `a short form of the category is taken out`() {
        assertEquals("NPO 1  [1080p]", short("T2: NPO 1  [1080p]", "NL: TELE2 VERMAAK   [1080p]"))
        assertEquals("LA 1  [1080p]", short("ES-C: LA 1  [1080p]", "ESP: CABEL TV  [1080p]"))
        assertEquals("NPO 2", short("NL-CW: NPO 2", "NL: CAIWAY  [1080p]"))
        assertEquals("ALIBI [720p]", short("UK-NOWTV: ALIBI [720p]", "UK: NOW TV [1080p]"))
        assertEquals("Burnley [1080p]", short("CHAMP: Burnley [1080p]", "UK: CHAMPIONSHIP [1080p]"))
        assertEquals("QUEST [720p]", short("D+: QUEST [720p]", "UK: DISCOVERY + [1080p]"))
    }

    @Test
    fun `a channel's number is kept`() {
        // Not matched to the "1080p" of a tag.
        assertNull(short("AHL 10 : 8pm Chicago Wolves vs Cleveland Monsters", "CAN: AHL [PPV EVENTS] [1080p]"))
        assertNull(short("PSF08: 15:00 Brentford vs Eintracht Frankfurt", "UK: PSF [PPV EVENTS] [1080p]"))
    }

    @Test
    fun `a prefix that says more than the category is kept`() {
        assertNull(short("EN: SUGAR RUSH [1080p]", "UK: [24/7 O-D] MOVIES AND SERIES [1080p]"))
        assertNull(short("USA: FITE TV 1 [720p]", "GLOBAL: [24/7 O-D] PRIME VIDEO   [1080p]"))
        assertNull(short("GOLD: DR 1  [1080p]", "DK:   [1080p]"))
        assertNull(short("Next: Arsenal vs Chelsea", "UK: EPL [PPV EVENTS]"))
        assertNull(short("BBC ONE", "UK: ENTERTAINMENT"))
        assertNull(short("CA (SN+ 001): Raptors", "CAN: SPORTSNET+"))
        // A country, a US state or a language is not a short form of the category, though its letters are in it.
        assertNull(short("LA: KABC 7", "USA: LOCALS"))
        assertNull(short("CA: CBC", "USA: CABLE"))
        assertNull(short("EN: News", "USA: ENTERTAINMENT"))
        assertNull(short("UT: SALT LAKE CITY: UNIVISION 32", "USA: LATIN UNIMAS"))
    }

    @Test
    fun `a name is never only tags`() {
        assertNull(short("USA: [1080p]", "USA: TV"))
        assertNull(short("USA:", "USA: TV"))
    }

    /**
     * It runs for each channel of a list on a slow TV. What this thread allocates stands in for the cost, as in
     * ProgrammeKindTest: unlike CPU time, it does not depend on how busy the machine is.
     */
    @Test
    fun `short names cost little`() {
        val thread = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        assertTrue("this JVM doesn't count allocations", thread.isThreadAllocatedMemoryEnabled)
        val names = ShortChannelNames.Names { "USA: SPORTS NETWORK [1080p]" }
        fun allocated(name: String): Long {
            val start = thread.currentThreadAllocatedBytes
            repeat(NAMES) { names.of(name, "1") }
            return (thread.currentThreadAllocatedBytes - start) / NAMES
        }
        repeat(5) {
            allocated("ESPN 2 [1080p]")
            allocated("USA: ESPN 2 [1080p]")
        }
        val plain = allocated("ESPN 2 [1080p]")
        val prefixed = allocated("USA: ESPN 2 [1080p]")
        println("Short names: $plain bytes for a name with no prefix, $prefixed bytes for one with a prefix")
        assertTrue("a name with no prefix allocates $plain bytes", plain < NO_PREFIX_BYTES)
        assertTrue("a name with a prefix allocates $prefixed bytes", prefixed < PREFIX_BYTES)
    }

    private companion object {
        const val NAMES = 10_000
        const val NO_PREFIX_BYTES = 16
        const val PREFIX_BYTES = 2_048
    }
}
