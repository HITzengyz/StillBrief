package com.focusinbox.app

import android.database.sqlite.SQLiteDatabase
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal data class DailyReview(val date: LocalDate,val hours: LongArray,val rounds: Long,val collected: Long,val delivered: Long,
    val selected:Long=0,val longest:Stretch?=null) {
    val focused get()=hours.sum()
}

internal fun createReviewTables(db: SQLiteDatabase) {
    db.execSQL("ALTER TABLE batches ADD COLUMN deliveredAt INTEGER NOT NULL DEFAULT 0")
    db.execSQL("CREATE TABLE focus_spans(startAt INTEGER NOT NULL,endAt INTEGER NOT NULL DEFAULT 0)")
    db.execSQL("CREATE UNIQUE INDEX running_span ON focus_spans(endAt) WHERE endAt=0")
    db.execSQL("CREATE TABLE focus_finishes(firstAt INTEGER NOT NULL,lastAt INTEGER NOT NULL,intervalMs INTEGER NOT NULL,amount INTEGER NOT NULL)")
    // Pre-upgrade history has no pause times. Track an existing session from this instant onward.
    db.execSQL("INSERT INTO focus_spans(startAt) SELECT ? FROM timer WHERE state='RUNNING'",arrayOf(System.currentTimeMillis()))
}

internal fun Store.beginSpan(now: Long) =
    writableDatabase.execSQL("INSERT INTO focus_spans(startAt) VALUES(?)",arrayOf(now))

internal fun Store.endSpan(now: Long) =
    writableDatabase.execSQL("UPDATE focus_spans SET endAt=MAX(startAt,?) WHERE endAt=0",arrayOf(now))

/** One row also covers a delayed alarm crossing many empty rounds, including a shorter last one. */
internal fun Store.recordFinishes(first: Long,last: Long,interval: Long,amount: Long) =
    writableDatabase.execSQL("INSERT INTO focus_finishes VALUES(?,?,?,?)",arrayOf(first,last,interval,amount))

internal fun Store.clearReview(now: Long) {
    writableDatabase.execSQL("DELETE FROM focus_finishes")
    writableDatabase.execSQL("DELETE FROM focus_spans")
    if(timer().state=="RUNNING") beginSpan(now)
}

internal fun Store.roundSpan(t: Store.Timer,now: Long): Long {
    if(t.state=="IDLE") return t.interval
    val limit=if(t.state=="RUNNING") minOf(now,t.end) else now
    var elapsed=0L
    readableDatabase.rawQuery("SELECT startAt,endAt FROM focus_spans WHERE (endAt=0 OR endAt>?) AND startAt<?",
        arrayOf(t.start.toString(),limit.toString())).use { rows ->
        while(rows.moveToNext()) {
            val begin=maxOf(t.start,rows.getLong(0))
            val finish=minOf(limit,rows.getLong(1).takeIf { it>0 } ?: limit)
            elapsed+=(finish-begin).coerceAtLeast(0)
        }
    }
    return (elapsed+if(t.state=="RUNNING") t.end-limit else t.remaining).coerceAtLeast(1)
}

internal fun Store.dailyReview(date: LocalDate,now: Long=System.currentTimeMillis(),
    zone: ZoneId=ZoneId.systemDefault()): DailyReview = transaction {
    val start=date.atStartOfDay(zone).toInstant().toEpochMilli()
    val end=date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val until=minOf(end,now)
    val hours=LongArray(24)
    if(until<=start) return@transaction DailyReview(date,hours,0,0,0)
    val db=readableDatabase
    val args=arrayOf(start.toString(),end.toString())
    val openEnd=timer().let { if(it.state=="RUNNING") minOf(until,it.end) else until }
    var longest:Stretch?=null
    db.rawQuery("SELECT startAt,endAt FROM focus_spans WHERE (endAt=0 OR endAt>?) AND startAt<?",args).use { spans ->
        while(spans.moveToNext()) {
            var cursor=maxOf(spans.getLong(0),start)
            val to=minOf(spans.getLong(1).takeIf { it>0 } ?: openEnd,until)
            if(to-cursor>(longest?.let { it.end-it.start } ?: 0L)) longest=Stretch(cursor,to)
            while(cursor<to) {
                val local=Instant.ofEpochMilli(cursor).atZone(zone)
                val next=local.withMinute(0).withSecond(0).withNano(0).plusHours(1).toInstant().toEpochMilli()
                val step=minOf(to,next)
                hours[local.hour]+=step-cursor
                cursor=step
            }
        }
    }
    var rounds=0L
    db.rawQuery("SELECT firstAt,lastAt,intervalMs,amount FROM focus_finishes WHERE lastAt>? AND firstAt<=?",args).use { rows ->
        while(rows.moveToNext()) {
            fun through(at: Long)=when {
                at<rows.getLong(0) -> 0L
                at>=rows.getLong(1) -> rows.getLong(3)
                else -> 1+(at-rows.getLong(0))/rows.getLong(2)
            }
            rounds+=through(until)-through(start)
        }
    }
    fun count(sql: String)=db.rawQuery(sql,args).use { it.moveToFirst(); it.getLong(0) }
    // Standalone verification codes have no focus round.
    val collected=count("SELECT COUNT(*) FROM notices WHERE roundId>0 AND at>=? AND at<?")
    val delivered=count("SELECT COUNT(*) FROM batches WHERE roundId>0 AND state='DONE' AND deliveredAt>=? AND deliveredAt<?")
    val selected=count("""SELECT COUNT(*) FROM notices n JOIN batches b ON n.batch=b.id
        WHERE n.roundId>0 AND n.at>=? AND n.at<? AND instr(','||b.ids||',',','||n.id||',')>0""")
    DailyReview(date,hours,rounds,collected,delivered,selected,longest)
}
