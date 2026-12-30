package com.focusinbox.app

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class SummaryViewTest {
    private fun batch(id: Long,state: String="EMPTY",time: Long=1000L) =
        Batch(id,state,time,"","","")
    @Test fun groupOnlyConsecutiveQuietChecksWithinOneDay() {
        val rows=listOf(batch(9),batch(8),batch(7,"FAILED"),batch(6),batch(4),batch(3,time=-1),batch(2,time=-2))
        assertEquals(listOf(listOf(9L,8L),listOf(7L),listOf(6L),listOf(4L),listOf(3L,2L)),
            rows.quietRuns(ZoneOffset.UTC).map { it.map(Batch::id) })
    }
    @Test fun parseSelectedIdsWithoutSubstringMatchesAndKeepOldBatchesReadable() {
        assertEquals(emptySet<Long>(),batch(1).selectedIds())
        assertEquals(setOf(12L,109L),batch(2).copy(ids="12, 109,12").selectedIds())
    }
}
