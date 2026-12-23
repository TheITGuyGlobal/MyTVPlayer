package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.data.db.ProgrammeEntity
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgrammeWriterTest {
    /**
     * A programme is not written again when every column but the stamp is as stored. If a new column is not in the
     * compare, a programme where only that column changed keeps its old value.
     */
    @Test
    fun `the search for a stored programme compares every column apart from the stamp`() {
        val columns = ProgrammeEntity::class.java.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
            .map { it.name }
            .toSet()
        val compared = Regex("""(\w+) (?:=|IS) \?""").findAll(ProgrammeWriter.FIND.substringAfter("WHERE"))
            .map { it.groupValues[1] }
            .toList()
        assertEquals(compared.size, compared.toSet().size)
        assertEquals(columns - "stamp", compared.toSet())
    }
}
