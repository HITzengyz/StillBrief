package com.focusinbox.app

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Only runs against an explicitly provisioned loopback fixture in the isolated QA build. */
class LinkedDesktopTest {
    @Test fun controlsFromDesktopWindow() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val file=File(c.filesDir,"desktop-test.json")
        assumeTrue(c.packageName.endsWith(".plannerqa") && file.isFile)
        val profile=file.readText()
        val api=PlanRemote(profile)
        require(api.origin.startsWith("https://127.0.0.1:"))
        val config=Settings(c)
        require(!config.paired)
        config.planProfile=profile
        try {
            DesktopLink.refresh(c,visible=true,reset=true)
            println("PHONE_READY")
            for(next in listOf("RUNNING","PAUSED","RUNNING","IDLE")) {
                var seen=false
                for(i in 1..600) {
                    if(Store(c).use { it.timer().state }==next) { seen=true; break }
                    Thread.sleep(100)
                }
                assertTrue("Missing "+next,seen)
                println("PHONE_"+next)
            }
            Thread.sleep(800)
        } finally {
            config.planProfile=""
            DesktopLink.refresh(c,visible=false,reset=true)
            file.delete()
        }
    }
}
