package com.focusinbox.app

import android.content.ContentValues
import android.content.ContentUris
import android.provider.CalendarContract.Events as E
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.time.LocalDate

class CalendarTest {
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val c=ins.targetContext

    @Test fun onlyOurTaggedEventsAreChanged() {
        assumeTrue(c.packageName.endsWith(".plannerqa"))
        for(p in PlanCalendar.permissions) ins.uiAutomation.grantRuntimePermission(c.packageName,p)
        val api=PlanCalendar(c)
        val cal=api.local()
        assertTrue(cal.local)
        assertEquals(cal.id,api.local().id)
        val start=LocalDate.of(2027,1,1).zero()
        val event=PlanEvent("2027-01-01/"+newId(),"论文初稿",start,start+3600000L)
        val resolver=c.contentResolver
        val args=arrayOf(cal.id.toString())
        fun rows()=resolver.query(E.CONTENT_URI,arrayOf(E._ID,E.TITLE,E.DTSTART),
            E.CALENDAR_ID+"=? AND "+E.DELETED+"=0",args,null)!!.use {
            buildMap { while(it.moveToNext()) put(it.getString(1),it.getLong(0) to it.getLong(2)) }
        }
        assumeTrue(rows().isEmpty())
        val other=resolver.insert(E.CONTENT_URI,ContentValues().apply {
            put(E.CALENDAR_ID,cal.id);put(E.DTSTART,start);put(E.DTEND,event.end)
            put(E.TITLE,"unrelated");put(E.EVENT_TIMEZONE,plannerZone.id)
        })!!
        try {
            api.publish(cal,listOf(event))
            val before=rows()
            assertEquals(2,before.size)
            api.publish(cal,listOf(event))
            assertEquals(before,rows())
            api.publish(cal,listOf(event.copy(title="修订",start=start+60000)))
            assertEquals(before.getValue(event.title).first to start+60000,rows()["修订"])
            api.publish(cal,emptyList())
            assertEquals(mapOf("unrelated" to (ContentUris.parseId(other) to start)),rows())
        } finally { resolver.delete(other,null,null) }
    }
}
