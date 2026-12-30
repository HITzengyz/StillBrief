package com.focusinbox.app

import android.content.res.Resources
import android.widget.TextView
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** The timer stores just the line number. Both languages use the same order. */
internal object RoundNotes {
    const val COUNT = 800

    fun next(previous: Int): Int {
        if (previous !in 0 until COUNT) return Random.nextInt(COUNT)
        return (previous + Random.nextInt(1, COUNT)) % COUNT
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
