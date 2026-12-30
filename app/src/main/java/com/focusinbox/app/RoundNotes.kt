package com.focusinbox.app

import android.content.res.Resources
import android.widget.TextView
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** The timer stores just the line number. Both languages use the same order. */
internal object RoundNotes {
    const val COUNT = 1076

    // One-based lines in release order. Append new entries, including reclassified
    // notes, so the saved deck size identifies exactly which slips to add.
    private val pickupLines = (
        (1..20) + listOf(86, 205, 212, 249) + (801..860) + (866..950) +
            listOf(202, 203, 236, 290, 300) + (951..COUNT)
    ).toIntArray()

    fun isPickup(index: Int) = index + 1 in pickupLines

    data class Draw(val index: Int, val state: String)

    /** Four pickup slips, then one other note. State is phase:deckSize:remainingLines. */
    fun next(previous: Int, state: String?, random: Random = Random.Default): Draw {
        val phase = state?.substringBefore(':')?.toInt() ?: 0
        val remaining = remainingLines(state?.substringAfter(':'), previous, random)
        if (phase == 4) {
            var other: Int
            do {
                other = random.nextInt(COUNT)
            } while (isPickup(other))
            return Draw(other, "0:${pickupLines.size}:$remaining")
        }
        val index = remaining.substringBefore(',').toInt() - 1
        val rest = remaining.substringAfter(',', "").ifEmpty { shuffled(index, random) }
        return Draw(index, "${phase + 1}:${pickupLines.size}:$rest")
    }

    private fun remainingLines(saved: String?, previous: Int, random: Random): String {
        if (saved == null) return shuffled(previous, random)
        // 2.9.2 stored just the remaining lines of its 169-slip deck.
        val size = saved.substringBefore(':', "169").toInt()
        val remaining = saved.substringAfter(':')
        if (size == pickupLines.size) return remaining
        val expanded = remaining.split(',').map { it.toInt() } + pickupLines.drop(size)
        return shuffled(previous, random, expanded.toIntArray())
    }

    private fun shuffled(previous: Int, random: Random, order: IntArray = pickupLines.copyOf()): String {
        order.shuffle(random)
        if (order.first() == previous + 1) {
            val other = random.nextInt(1, order.size)
            order[0] = order[other]
            order[other] = previous + 1
        }
        return order.joinToString(",")
    }

    fun read(resources: Resources, index: Int): String {
        require(index in 0 until COUNT)
        // A newline is a single byte in UTF-8. Only decode the selected line.
        return resources.openRawResource(R.raw.round_notes).buffered(1024).use { input ->
            val line = ByteArrayOutputStream(64)
            var row = 0
            while (true) {
                when (val b = input.read()) {
                    -1 -> break
                    '\n'.code -> if (row++ == index) break
                    '\r'.code -> Unit
                    else -> if (row == index) line.write(b)
                }
            }
            check(line.size() > 0) { "Missing round note $index" }
            line.toString("UTF-8")
        }
    }

    fun bind(view: TextView, timer: Store.Timer) {
        if (view.tag == timer.noteIndex) return
        view.text = read(view.resources, timer.noteIndex)
        view.tag = timer.noteIndex
    }
}

internal fun Store.Timer.roundProgress(resources: Resources): String =
    when {
        maxRounds>0 -> resources.getString(R.string.limit_progress,completedRounds+1,maxRounds)
        stopAt>0 -> resources.getString(R.string.limit_progress_time,completedRounds+1,clockText(minuteOfDay(stopAt)))
        else -> resources.getString(R.string.round_progress, completedRounds + 1, completedRounds)
    }
