package com.focusinbox.app

import java.io.File
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class RoundNotesTest {
    private val root = listOf(File("."), File("..")).first { File(it, "docs/round-notes.md").isFile }

    // Derive the expected set from the cited examples, independently of the app's index ranges.
    private val verified by lazy {
        val notes = File(root, "app/src/main/res/raw/round_notes.txt").readLines()
        val table = File(root, "docs/round-notes.md").readText()
            .substringAfter("## 取单口令\n").substringBefore("\n## ")
        val codes = table.lineSequence().filter { it.startsWith("| ") && it[2].isDigit() }
            .flatMap { it.split('|')[2].trim().split('、') }.toList()
        val indices = codes.map { notes.indexOf(it) }.toSet()
        assertFalse(indices.contains(-1))
        assertEquals(codes.size, indices.size)
        indices
    }

    @Test fun everyFiveRoundsContainFourPickupSlipsAndEveryDeckIsComplete() {
        val random = Random(35)
        var previous = -1
        var state: String? = null
        val slips = mutableListOf<Int>()
        repeat(verified.size) {
            val group = List(5) {
                val draw = RoundNotes.next(previous, state, random)
                assertTrue(draw.index in 0 until RoundNotes.COUNT)
                assertNotEquals(previous, draw.index)
                previous = draw.index
                state = draw.state
                draw.index
            }
            assertTrue(group.take(4).all { it in verified })
            assertFalse(group.last() in verified)
            slips.addAll(group.take(4))
        }
        val decks = slips.chunked(verified.size)
        decks.forEach { assertEquals(verified, it.toSet()) }
        decks.zipWithNext().forEach { (before, after) ->
            assertNotEquals(before, after)
            assertNotEquals(before.last(), after.first())
        }
    }

    @Test fun firstDrawAfterUpgradeAvoidsThePreviouslyDisplayedSlip() {
        val first = RoundNotes.next(-1, null, Random(42)).index
        val upgraded = RoundNotes.next(first, null, Random(42))
        assertTrue(upgraded.index in verified)
        assertNotEquals(first, upgraded.index)
    }
}
