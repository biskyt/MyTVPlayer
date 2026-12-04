package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.data.db.EpgSourceEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/** Guides from one server download one at a time. Others download at the same time, also through a proxy. */
class DownloadGroupsTest {
    @Test
    fun `guides from one server download one at a time`() {
        val provider = EpgSourceEntity(id = 1, name = "Provider", url = "http://provider.example:8080/xmltv.php", playlistId = 1)
        val other = EpgSourceEntity(id = 2, name = "Other", url = "https://guides.example/uk.xml.gz", playlistId = 1)
        val again = EpgSourceEntity(id = 3, name = "Again", url = "http://PROVIDER.example:8080/xmltv.php?n=2", playlistId = 2)
        val otherPort = EpgSourceEntity(id = 4, name = "Other port", url = "http://provider.example:80/xmltv.php", playlistId = 2)

        val groups = downloadGroups(listOf(provider, other, again, otherPort)).map { group -> group.map { it.id } }.toSet()

        assertEquals(setOf(listOf(1L, 3L), listOf(2L), listOf(4L)), groups)
    }
}
