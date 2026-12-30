package com.focusinbox.app

import android.content.ComponentName
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue

/** Only a test emulator may be granted listener access. Never change the setting on a phone. */
internal fun withWidgetListener(test: () -> Unit) {
    val ins=InstrumentationRegistry.getInstrumentation()
    val c=ins.targetContext
    val hadAccess=c.notificationAccess()
    assumeTrue("Requires notification access on a device",hadAccess || Build.HARDWARE in listOf("ranchu","goldfish"))
    fun grant(enable: Boolean) {
        val component=ComponentName(c,InboxListener::class.java).flattenToString()
        val action=if(enable) "allow_listener" else "disallow_listener"
        val pipe=ins.uiAutomation.executeShellCommand("cmd notification $action $component")
        ParcelFileDescriptor.AutoCloseInputStream(pipe).use { it.readBytes() }
    }
    try {
        if(!hadAccess) grant(true)
        val until=SystemClock.uptimeMillis()+5000
        while(!InboxListener.connected && SystemClock.uptimeMillis()<until) SystemClock.sleep(40)
        check(c.notificationAccess() && InboxListener.connected) { "Test listener did not connect" }
        test()
    } finally {
        if(!hadAccess) grant(false)
    }
}
