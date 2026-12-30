package com.focusinbox.app

enum class WidgetAction { START, START_25, START_35, START_45, PAUSE, RESUME, ANALYZE, END, SETUP }

enum class WidgetAccess { CONNECTED, DISCONNECTED, MISSING }

/** One timer has one current token. Protect the newly bound command, not the first tap. */
internal class WidgetTapGuard {
    companion object { const val WINDOW_MS = 450L }
    private var source = 0
    private var token = 0L
    private var until = 0L
    private var presetStart = false

    fun changed(widgetId: Int, nextToken: Long, now: Long, fromPresetButton: Boolean = false) {
        presetStart = fromPresetButton
        source = widgetId
        token = nextToken
        until = now + WINDOW_MS
    }

    fun blocksLink(widgetId: Int, expectedToken: Long, now: Long) =
        presetStart && blocks(widgetId, expectedToken, now)

    fun blocks(widgetId: Int, expectedToken: Long, receivedAt: Long) =
        widgetId != 0 && widgetId == source && expectedToken == token && receivedAt < until
}

data class WidgetState(
    val timerState: String, val token: Long, val end: Long, val remaining: Long,
    val minutes: Int, val loop: Boolean, val pending: Long, val busy: Boolean,
    val ready: Boolean, val lastState: String="", val preset: FocusPreset?=null,
    val access: WidgetAccess=WidgetAccess.CONNECTED,val completed: Long=0,val span: Long=minutes*60_000L
) {
    val active get()=timerState=="RUNNING" || timerState=="PAUSED"
    val primary: WidgetAction get()=when {
        timerState=="PAUSED" -> WidgetAction.RESUME
        access==WidgetAccess.MISSING || !ready -> WidgetAction.SETUP
        timerState=="RUNNING" -> WidgetAction.ANALYZE
        else -> WidgetAction.START
    }
    val primaryEnabled get()=primary!=WidgetAction.ANALYZE || (!busy && pending>0)
    fun allows(action: WidgetAction,expectedToken: Long): Boolean = token==expectedToken && when(action) {
        WidgetAction.START,WidgetAction.START_25,WidgetAction.START_35,WidgetAction.START_45 -> ready && access!=WidgetAccess.MISSING && timerState=="IDLE"
        WidgetAction.PAUSE -> timerState=="RUNNING"
        WidgetAction.RESUME -> timerState=="PAUSED"
        WidgetAction.ANALYZE -> ready && access!=WidgetAccess.MISSING && timerState=="RUNNING" && !busy && pending>0
        WidgetAction.END -> active
        WidgetAction.SETUP -> false // Only the explicit settings PendingIntent opens an Activity.
    }
    fun remainingAt(now: Long)=when(timerState) {
        "RUNNING" -> (end-now).coerceAtLeast(0)
        "PAUSED" -> remaining.coerceAtLeast(0)
        else -> minutes*60_000L
    }
    companion object {
        fun time(millis: Long): String {
            val seconds=(millis.coerceAtLeast(0)+999)/1000
            return "%02d:%02d".format(java.util.Locale.ROOT,seconds/60,seconds%60)
        }
    }
}
