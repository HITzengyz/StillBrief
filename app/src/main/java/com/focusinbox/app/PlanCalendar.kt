package com.focusinbox.app

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars as Cal
import android.provider.CalendarContract.Events as Event
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class PlanEvent(val key:String,val title:String,val start:Long,val end:Long)
internal fun TimeBook.planEvents(date:LocalDate?=null,name:(Project)->String={it.name})=
    days.toSortedMap().filterKeys { date==null || it==date }.flatMap { (k,d) ->
        d.slots.map { s ->
            PlanEvent(k.toString()+"/"+s.id,s.title.ifBlank { project(s.project)?.let(name) ?: s.project },
                k.zero()+s.from*60000L,k.zero()+s.until*60000L)
        }
    }

internal object ICalendar {
    private val stamp=DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'",Locale.ROOT).withZone(ZoneOffset.UTC)
    private fun utc(time:Long)=stamp.format(Instant.ofEpochMilli(time))
    private fun escape(s:String)=s.replace("\\","\\\\").replace("\r\n","\n").replace('\r','\n')
        .replace("\n","\\n").replace(",","\\,").replace(";","\\;")
    fun render(events:List<PlanEvent>,now:Long=System.currentTimeMillis())=buildString {
        // RFC 5545 folds by octets, including the continuation space. Preserve UTF-8 code points.
        fun line(value:String) {
            var size=0
            var i=0
            while(i<value.length) {
                val cp=Character.codePointAt(value,i)
                val bytes=when { cp<128 -> 1; cp<2048 -> 2; cp<65536 -> 3; else -> 4 }
                if(size+bytes>75) { append("\r\n "); size=1 }
                appendCodePoint(cp); size+=bytes; i+=Character.charCount(cp)
            }
            append("\r\n")
        }
        line("BEGIN:VCALENDAR"); line("VERSION:2.0"); line("PRODID:-//StillBrief//Shixu//ZH")
        for(e in events) {
            line("BEGIN:VEVENT"); line("UID:"+e.key.replace('/','-')+"@stillbrief.local")
            line("DTSTAMP:"+utc(now)); line("DTSTART:"+utc(e.start)); line("DTEND:"+utc(e.end))
            line("SUMMARY:"+escape(e.title)); line("END:VEVENT")
        }
        line("END:VCALENDAR")
    }
}

internal data class CalendarTarget(val id:Long,val name:String,val account:String,val type:String) {
    val local get()=type==CalendarContract.ACCOUNT_TYPE_LOCAL
    fun same(other:CalendarTarget)=id==other.id && account==other.account && type==other.type
    fun label(c:Context)=name+" · "+if(local) c.getString(R.string.sync_local) else account
}

internal class PlanCalendar(private val c:Context) {
    private val resolver=c.contentResolver
    private val ownerPrefix by lazy {
        val prefs=c.planPrefs()
        val owner=prefs.getString("calendarOwner",null) ?: newId().also {
            if(!prefs.edit().putString("calendarOwner",it).commit()) throw IOException()
        }
        "stillbrief://plans/$owner/"
    }
    private val localName=c.packageName+".plans"
    fun permitted()=permissions.all { c.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }
    fun writable():List<CalendarTarget> {
        val fields=arrayOf(Cal._ID,Cal.CALENDAR_DISPLAY_NAME,Cal.ACCOUNT_NAME,Cal.ACCOUNT_TYPE)
        val rows=resolver.query(Cal.CONTENT_URI,fields,Cal.CALENDAR_ACCESS_LEVEL+">=? AND "+Cal.DELETED+"=0",
            arrayOf(Cal.CAL_ACCESS_CONTRIBUTOR.toString()),null) ?: throw IOException()
        return rows.use {
            buildList {
                while(it.moveToNext()) add(CalendarTarget(it.getLong(0),it.getString(1).orEmpty(),it.getString(2).orEmpty(),it.getString(3).orEmpty()))
            }
        }
    }
    fun local():CalendarTarget {
        writable().firstOrNull { it.local && it.account==localName }?.let { return it }
        val uri=Cal.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER,"true")
            .appendQueryParameter(Cal.ACCOUNT_NAME,localName)
            .appendQueryParameter(Cal.ACCOUNT_TYPE,CalendarContract.ACCOUNT_TYPE_LOCAL).build()
        val values=ContentValues().apply {
            put(Cal.ACCOUNT_NAME,localName);put(Cal.ACCOUNT_TYPE,CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Cal.NAME,"StillBrief");put(Cal.CALENDAR_DISPLAY_NAME,c.getString(R.string.sync_new_calendar))
            put(Cal.OWNER_ACCOUNT,localName);put(Cal.CALENDAR_COLOR,0xff3168db.toInt())
            put(Cal.CALENDAR_ACCESS_LEVEL,Cal.CAL_ACCESS_OWNER);put(Cal.VISIBLE,1);put(Cal.SYNC_EVENTS,1)
            put(Cal.CALENDAR_TIME_ZONE,plannerZone.id)
        }
        val created=resolver.insert(uri,values) ?: throw IOException()
        return writable().firstOrNull { it.id==ContentUris.parseId(created) } ?: throw IOException()
    }

    // Only touch our tagged rows in the selected calendar. Recheck ownership on every write.
    fun publish(target:CalendarTarget,events:List<PlanEvent>) {
        if(!permitted()) throw SecurityException()
        if(writable().none { target.same(it) }) throw IOException("Calendar unavailable")
        val fields=arrayOf(Event._ID,Event.CUSTOM_APP_URI,Event.TITLE,Event.DTSTART,Event.DTEND)
        val guard=Event.CALENDAR_ID+"=? AND "+Event.CUSTOM_APP_PACKAGE+"=? AND "+Event.DELETED+"=0"
        val args=arrayOf(target.id.toString(),c.packageName)
        val desired=events.associateBy { it.key }.toMutableMap()
        val changes=mutableListOf<ContentProviderOperation>()
        fun PlanEvent.values()=ContentValues().apply {
            put(Event.DTSTART,start);put(Event.DTEND,end)
            put(Event.EVENT_TIMEZONE,plannerZone.id);put(Event.TITLE,title)
        }
        val rows=resolver.query(Event.CONTENT_URI,fields,guard,args,null) ?: throw IOException()
        rows.use {
            while(it.moveToNext()) {
                val link=it.getString(1) ?: continue
                if(!link.startsWith(ownerPrefix)) continue
                val event=desired.remove(link.removePrefix(ownerPrefix))
                val where=guard+" AND "+Event._ID+"=? AND "+Event.CUSTOM_APP_URI+"=?"
                val match=args+arrayOf(it.getLong(0).toString(),link)
                val op=when {
                    event==null -> ContentProviderOperation.newDelete(Event.CONTENT_URI)
                    event.title!=it.getString(2) || event.start!=it.getLong(3) || event.end!=it.getLong(4) ->
                        ContentProviderOperation.newUpdate(Event.CONTENT_URI).withValues(event.values())
                    else -> continue
                }
                changes.add(op.withSelection(where,match).withExpectedCount(1).build())
            }
        }
        for(event in desired.values) {
            val values=event.values().apply {
                put(Event.CALENDAR_ID,target.id)
                put(Event.CUSTOM_APP_PACKAGE,c.packageName);put(Event.CUSTOM_APP_URI,ownerPrefix+event.key)
                put(Event.HAS_ALARM,0)
            }
            changes.add(ContentProviderOperation.newInsert(Event.CONTENT_URI).withValues(values).build())
        }
        for(batch in changes.chunked(60)) resolver.applyBatch(CalendarContract.AUTHORITY,ArrayList(batch))
    }

    companion object {
        val permissions=arrayOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR)
    }
}
