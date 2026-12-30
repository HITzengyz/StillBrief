package com.focusinbox.app

import android.content.res.Resources
import android.widget.TextView
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** The timer stores just the line number. Both languages use the same order. */
internal object RoundNotes {
    const val COUNT = 950

    // One-based line numbers from docs/round-notes.md. The five red-cup illustrations
    // (861–865) are not pickup slips. The timer itself uses zero-based indices.
    private val pickupLines = ((1..20) + listOf(86, 205, 212, 249) + (801..860) + (866..COUNT)).toIntArray()

    fun isPickup(index: Int) = index + 1 in pickupLines

    data class Draw(val index: Int, val state: String)

    /** Four pickup slips, then one other note. Persist only the phase and remaining line numbers. */
    fun next(previous: Int, state: String?, random: Random = Random.Default): Draw {
        val phase = state?.substringBefore(':')?.toInt() ?: 0
        val remaining = state?.substringAfter(':') ?: shuffled(previous, random)
        if (phase == 4) {
            var other: Int
            do {
                other = random.nextInt(COUNT)
            } while (isPickup(other))
            return Draw(other, "0:$remaining")
        }
        val index = remaining.substringBefore(',').toInt() - 1
        val rest = remaining.substringAfter(',', "").ifEmpty { shuffled(index, random) }
        return Draw(index, "${phase + 1}:$rest")
    }

    private fun shuffled(previous: Int, random: Random): String {
        val order = pickupLines.copyOf()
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
    resources.getString(R.string.round_progress, completedRounds + 1, completedRounds)
