package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.data.db.ProgrammeEntity
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgrammeWriterTest {
    /**
     * A programme gets only a new stamp when every column but the stamp is as stored. If a new column is not in the
     * compare, a programme where only that column changed keeps its old value.
     */
    @Test
    fun `the restamp compares every column of a programme apart from the stamp`() {
        val columns = ProgrammeEntity::class.java.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
            .map { it.name }
            .toSet()
        val compared = Regex("""(\w+) (?:=|IS) \?""").findAll(ProgrammeWriter.RESTAMP.substringAfter("WHERE"))
            .map { it.groupValues[1] }
            .toList()
        assertEquals(compared.size, compared.toSet().size)
        assertEquals(columns - "stamp", compared.toSet())
    }
}
