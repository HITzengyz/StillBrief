package com.focusinbox.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

/** Zero expiry means the current round (or the next one if idle). */
internal data class FocusWatch(val match: NoticeMatch,val startedAt: Long,val expiresAt: Long,val immediate: Boolean) {
    fun accepts(n: Notice,roundStart: Long): Boolean {
        val since=maxOf(roundStart,startedAt)
        if(n.at<since || (n.sourceTime>0 && n.sourceTime<since) || (expiresAt>0 && n.at>=expiresAt)) return false
        return match.watchMatches(n)
    }
    fun text(n: Notice)=n.directText()
}

internal fun Notice.directText()=listOf(app,title).filter { it.isNotBlank() }.joinToString(" · ")+"\n"+body

// Verification messages have a separate opt-in. Apply the same exclusions in the preview.
internal fun NoticeMatch.watchMatches(n: Notice) = !n.hidden && !n.summary && n.body.isNotBlank() &&
    matches(n) && !VerificationCodes.containsCode(n.title,n.body)

internal fun createWatchTables(db: SQLiteDatabase) {
    db.execSQL("""CREATE TABLE focus_watch(id INTEGER PRIMARY KEY CHECK(id=1),
        pkg TEXT NOT NULL,app TEXT NOT NULL,title TEXT NOT NULL,keywords TEXT NOT NULL,
        startedAt INTEGER NOT NULL,expiresAt INTEGER NOT NULL,immediate INTEGER NOT NULL)""")
    db.execSQL("""CREATE TABLE watch_hits(noticeId INTEGER PRIMARY KEY,batchId INTEGER UNIQUE,
        activeKey TEXT,signature TEXT NOT NULL)""")
    db.execSQL("CREATE INDEX watch_notifications ON watch_hits(activeKey)")
}

internal fun Store.focusWatch(now: Long=System.currentTimeMillis()): FocusWatch? =
    readableDatabase.rawQuery("""SELECT pkg,app,title,keywords,startedAt,expiresAt,immediate
        FROM focus_watch WHERE expiresAt=0 OR expiresAt>?""",arrayOf(now.toString())).use { c ->
        if(!c.moveToFirst()) null else FocusWatch(NoticeMatch(c.getString(0),c.getString(1),c.getString(2),c.getString(3)),
            c.getLong(4),c.getLong(5),c.getInt(6)==1)
    }

internal fun Store.saveWatch(watch: FocusWatch?)=transaction {
    writableDatabase.delete("focus_watch",null,null)
    if(watch!=null) {
        val m=watch.match
        require(m.valid && (watch.expiresAt==0L || watch.expiresAt>watch.startedAt))
        writableDatabase.insertOrThrow("focus_watch",null,ContentValues().apply {
            put("id",1); put("pkg",m.pkg); put("app",m.app)
            put("title",m.title.trim()); put("keywords",m.words.joinToString(","))
            put("startedAt",watch.startedAt); put("expiresAt",watch.expiresAt); put("immediate",watch.immediate)
        })
    }
    Unit
}

/** A messaging-style update can repeat an earlier event in its expanded transcript. */
internal fun Store.previousHit(key: String): String? = readableDatabase.rawQuery(
    "SELECT signature FROM watch_hits WHERE activeKey=? ORDER BY noticeId DESC LIMIT 1",arrayOf(key)
).use { if(it.moveToFirst()) it.getString(0) else null }

/** Keep using the latest message after a match, but allow it again after a different reply. */
internal fun Store.advanceHit(key: String,anotherHit: Boolean) {
    if(anotherHit) writableDatabase.execSQL("UPDATE watch_hits SET activeKey=NULL WHERE activeKey=?",arrayOf(key))
    else writableDatabase.execSQL("UPDATE watch_hits SET signature='' WHERE activeKey=? AND signature!=''",arrayOf(key))
}

internal fun Store.recordHit(noticeId: Long,n: Notice,signature: String,roundId: Long,
                             message: String?,target: DeliveryTarget): Long? {
    val db=writableDatabase
    val batch=if(message!=null) makeDirectBatch(noticeId,roundId,n.at,message,target) else null
    db.execSQL("INSERT INTO watch_hits(noticeId,batchId,activeKey,signature) VALUES(?,?,?,?)",
        arrayOf(noticeId,batch,n.key,signature))
    return batch
}

internal fun Store.makeDirectBatch(noticeId: Long,roundId: Long,at: Long,message: String,target: DeliveryTarget): Long {
    val db=writableDatabase
    val id=db.insertOrThrow("batches",null,ContentValues().apply {
        put("state","READY"); put("created",at); put("target",target.name); put("roundId",roundId)
        put("ids",noticeId.toString()); put("message",message)
    })
    db.execSQL("UPDATE notices SET batch=? WHERE id=?",arrayOf(id,noticeId))
    return id
}
