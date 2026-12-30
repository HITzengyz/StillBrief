package com.focusinbox.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.ZoneId
import org.junit.*
import org.junit.Assert.*

class DailyReviewTest {
    private val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val name="focus-review-test.db"
    private lateinit var db: Store
    private val date=LocalDate.of(2026,10,10)
    private val zone=ZoneId.systemDefault()
    @Before fun before() { c.deleteDatabase(name); db=Store(c,name,emptySet()) { DeliveryTarget.LOCAL } }
    @After fun after() { db.close(); c.deleteDatabase(name) }
    private fun at(h: Int,m: Int=0)=date.atTime(h,m).atZone(zone).toInstant().toEpochMilli()

    @Test fun pauseResumeAndEarlyStopOnlyCountActiveMinutes() {
        db.startFocus(35,FocusMode.LOOP,at(8,45))
        val paused=db.pauseFocus(at(8,55))
        assertEquals(10*60000L,db.dailyReview(date,at(9,10)).focused)
        assertEquals(35*60000L,db.roundSpan(paused,at(9,10)))
        val resumed=db.startFocus(35,FocusMode.LOOP,at(9,15))
        assertEquals(35*60000L,db.roundSpan(resumed,at(9,20)))
        db.advanceTimer(now=at(9,40))
        db.stopFocus(at(9,45))
        val review=db.dailyReview(date,at(12))
        assertEquals(10*60000L,review.hours[8])
        assertEquals(30*60000L,review.hours[9])
        assertEquals(40*60000L,review.focused)
        assertEquals(1L,review.rounds)
        db.clear()
        assertEquals(0L,db.dailyReview(date,at(12)).focused)
        assertEquals(0L,db.dailyReview(date,at(12)).rounds)
    }
    @Test fun missedAlarmAcrossMidnightIncludesShortFinalRound() {
        db.startFocus(35,FocusMode.LOOP,at(23,25),limit=FocusLimit(until=45))
        val later=at(23,25)+180*60000
        db.advanceTimer(now=later)
        val first=db.dailyReview(date,later)
        val second=db.dailyReview(date.plusDays(1),later)
        assertEquals(35*60000L,first.focused)
        assertEquals(45*60000L,second.focused)
        assertEquals(1L,first.rounds)
        assertEquals(2L,second.rounds)
    }
    @Test fun onlySuccessfulDeliveriesCountAndGroupedMessagesOnlyCountOnce() {
        val now=System.currentTimeMillis()
        db.startFocus(35,FocusMode.LOOP,now-2000)
        val sample=Notice(key="a",pkg="p",app="App",title="Name",body="Test",at=now-1100,kind="private")
        assertTrue(db.insert(sample))
        assertTrue(db.insert(sample.copy(key="b",body="Test 2")))
        val id=db.createBatch(now-500)!!
        assertTrue(db.transition(id,"QUEUED","SEND_FAILED"))
        val today=LocalDate.now()
        assertEquals(0L,db.dailyReview(today).delivered)
        assertTrue(db.transition(id,"SEND_FAILED","DONE"))
        assertFalse(db.transition(id,"SEND_FAILED","DONE"))
        val review=db.dailyReview(today)
        assertEquals(2L,review.collected)
        assertEquals(1L,review.delivered)
    }
    @Test fun shareOnlyGrantsReadAccessToOnePng() {
        val source=Bitmap.createBitmap(40,25,Bitmap.Config.ARGB_8888)
        val intent=reviewIntent(c,source)
        assertEquals(Intent.ACTION_SEND,intent.action)
        assertEquals("image/png",intent.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,intent.flags)
        assertFalse(intent.hasExtra(Intent.EXTRA_TEXT))
        val data=intent.clipData!!
        assertEquals(1,data.itemCount)
        val uri=data.getItemAt(0).uri
        assertEquals("content",uri.scheme)
        assertEquals(c.packageName+".review",uri.authority)
        c.contentResolver.openInputStream(uri).use { assertEquals(40,BitmapFactory.decodeStream(it).width) }
        source.recycle()
    }
}
