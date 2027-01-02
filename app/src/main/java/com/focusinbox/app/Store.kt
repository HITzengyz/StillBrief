package com.focusinbox.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Batch(val id: Long, val state: String, val created: Long, val message: String, val error: String, val ids: String,val target: DeliveryTarget=DeliveryTarget.FEISHU,val roundId: Long=0,val roundStart: Long=0,val roundEnd: Long=0,val mode: FocusMode=FocusMode.SINGLE,val instantKey: String="",val watchNow: Boolean=false,val urgentNow: Boolean=false) {
    val direct get()=watchNow || urgentNow
}
class Store(context: Context, databaseName: String = "inbox.db", private val legacyExcluded: Set<String> = Settings(context).excluded,private val targetProvider: ()->DeliveryTarget = { Settings(context).destination }) : SQLiteOpenHelper(context, databaseName, null, 9) {
    companion object {
        private val lock = Any()
        // Active pages refresh on committed changes, without polling the whole history.
        @Volatile var revision=0L
            private set
    }
    private val appContext=context.applicationContext
    private val columns="id,nkey,pkg,app,title,body,at,kind,hidden,summary,sourceTime,ongoing,channelId,"+
        "EXISTS(SELECT 1 FROM watch_hits WHERE noticeId=notices.id AND urgent=0)"
    private val visible="NOT EXISTS (SELECT 1 FROM filters f WHERE f.pkg=notices.pkg AND (f.kind='app' OR (f.kind='body' AND f.value=notices.body) OR (f.kind='channel' AND f.value=notices.channelId)))"
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE notices(id INTEGER PRIMARY KEY AUTOINCREMENT, nkey TEXT NOT NULL, pkg TEXT NOT NULL, app TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, at INTEGER NOT NULL, kind TEXT NOT NULL, hidden INTEGER NOT NULL, summary INTEGER NOT NULL, sourceTime INTEGER NOT NULL DEFAULT 0, ongoing INTEGER NOT NULL DEFAULT 0, channelId TEXT NOT NULL DEFAULT '', fingerprint TEXT NOT NULL, batch INTEGER, roundId INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX notices_batch ON notices(batch)")
        db.execSQL("CREATE TABLE latest(nkey TEXT PRIMARY KEY, fingerprint TEXT NOT NULL)")
        db.execSQL("CREATE TABLE batches(id INTEGER PRIMARY KEY AUTOINCREMENT, state TEXT NOT NULL, created INTEGER NOT NULL, message TEXT NOT NULL DEFAULT '', error TEXT NOT NULL DEFAULT '', ids TEXT NOT NULL DEFAULT '', target TEXT NOT NULL DEFAULT 'FEISHU', roundId INTEGER NOT NULL DEFAULT 0, instantKey TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE timer(id INTEGER PRIMARY KEY CHECK(id=1), state TEXT NOT NULL, endAt INTEGER NOT NULL, remaining INTEGER NOT NULL, token INTEGER NOT NULL, startAt INTEGER NOT NULL DEFAULT 0, mode TEXT NOT NULL DEFAULT 'SINGLE', intervalMs INTEGER NOT NULL DEFAULT 1500000, roundId INTEGER NOT NULL DEFAULT 0, completedRounds INTEGER NOT NULL DEFAULT 0, noteIndex INTEGER NOT NULL DEFAULT -1)")
        db.execSQL("INSERT INTO timer(id,state,endAt,remaining,token) VALUES(1,'IDLE',0,0,0)")
        createRounds(db)
        createFilters(db)
        createCodeNotifications(db)
        createFocusTools(db)
        createSessionTools(db)
        createTriageTables(db)
    }
    private fun createTriageTables(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE watch_hits ADD COLUMN urgent INTEGER NOT NULL DEFAULT 0")
        db.execSQL("""CREATE TABLE reminder_feedback(id INTEGER PRIMARY KEY AUTOINCREMENT,
            noticeId INTEGER NOT NULL UNIQUE, choice TEXT NOT NULL)""")
    }
    private fun createSessionTools(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE timer ADD COLUMN maxRounds INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE timer ADD COLUMN stopAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE timer ADD COLUMN clipped INTEGER NOT NULL DEFAULT 0")
        for(table in listOf("presets","active_preset")) {
            db.execSQL("ALTER TABLE $table ADD COLUMN rounds INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE $table ADD COLUMN untilMinute INTEGER NOT NULL DEFAULT -1")
            db.execSQL("ALTER TABLE $table ADD COLUMN startMinute INTEGER NOT NULL DEFAULT -1")
        }
        db.execSQL("ALTER TABLE presets ADD COLUMN nextStart INTEGER NOT NULL DEFAULT 0")
        createReviewTables(db)
    }
    private fun createFocusTools(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE batches ADD COLUMN reviewed INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX batches_attention ON batches(state,reviewed,instantKey)")
        createMessageRules(db)
        createWatchTables(db)
        createPresets(db)
    }
    private fun createFilters(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE filters(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, pkg TEXT NOT NULL, app TEXT NOT NULL, value TEXT NOT NULL, UNIQUE(kind,pkg,value))")
        db.execSQL("CREATE TABLE meta(name TEXT PRIMARY KEY, value TEXT NOT NULL)")
    }
    private fun createRounds(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE focus_rounds(id INTEGER PRIMARY KEY AUTOINCREMENT,startAt INTEGER NOT NULL,endAt INTEGER NOT NULL,mode TEXT NOT NULL,intervalMs INTEGER NOT NULL,closed INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX notices_round ON notices(roundId,batch)")
    }
    private fun createCodeNotifications(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE code_notifications(nkey TEXT PRIMARY KEY,batchId INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        check(old in 1..8 && new==9) { "Unsupported database migration" }
        if(old<6) upgradeToSix(db,old)
        if(old<7) createFocusTools(db)
        if(old<8) createSessionTools(db)
        createTriageTables(db)
    }
    private fun upgradeToSix(db: SQLiteDatabase,old: Int) {
        // Empty rounds are pruned, so older versions cannot reconstruct a session count.
        db.execSQL("ALTER TABLE timer ADD COLUMN completedRounds INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE timer ADD COLUMN noteIndex INTEGER NOT NULL DEFAULT -1")
        if(old>=4 && db.rawQuery("SELECT 1 FROM timer WHERE state!='IDLE'",null).use { it.moveToFirst() })
            db.execSQL("UPDATE timer SET noteIndex=? WHERE id=1",arrayOf(nextNote(db,-1)))
        if(old==5) return
        db.execSQL("ALTER TABLE batches ADD COLUMN instantKey TEXT NOT NULL DEFAULT ''")
        createCodeNotifications(db)
        if(old==4) return
        if(old<2) {
            db.execSQL("ALTER TABLE notices ADD COLUMN ongoing INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE notices ADD COLUMN channelId TEXT NOT NULL DEFAULT ''")
            createFilters(db)
        }
        if(old<3) db.execSQL("ALTER TABLE batches ADD COLUMN target TEXT NOT NULL DEFAULT 'FEISHU'")
        db.execSQL("ALTER TABLE notices ADD COLUMN roundId INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE batches ADD COLUMN roundId INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE timer ADD COLUMN startAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE timer ADD COLUMN mode TEXT NOT NULL DEFAULT 'SINGLE'")
        db.execSQL("ALTER TABLE timer ADD COLUMN intervalMs INTEGER NOT NULL DEFAULT 1500000")
        db.execSQL("ALTER TABLE timer ADD COLUMN roundId INTEGER NOT NULL DEFAULT 0")
        createRounds(db)
        // Old timers have no collection start, so their unassigned cache cannot be attributed safely.
        db.execSQL("DELETE FROM notices WHERE batch IS NULL")
        db.execSQL("DELETE FROM latest")
        // Existing history stays reviewable, but upgrading never starts an old unsent batch.
        db.execSQL("UPDATE batches SET state='FAILED',error='@error:ANALYSIS_INTERRUPTED' WHERE state='QUEUED'")
        db.execSQL("UPDATE batches SET state='SEND_FAILED',error='@error:SEND_CONFIG' WHERE state='READY'")
        db.execSQL("UPDATE timer SET state='IDLE',endAt=0,remaining=0,token=token+1")
    }
    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        synchronized(lock) {
            db.beginTransaction()
            try {
                val migrated=db.rawQuery("SELECT 1 FROM meta WHERE name='legacyExcluded'",null).use { it.moveToFirst() }
                if(!migrated) {
                    legacyExcluded.forEach { pkg ->
                        val label=try { appContext.packageManager.getApplicationLabel(appContext.packageManager.getApplicationInfo(pkg,0)).toString() }
                            catch(_: android.content.pm.PackageManager.NameNotFoundException) { pkg }
                        db.execSQL("INSERT OR IGNORE INTO filters(kind,pkg,app,value) VALUES('app',?,?, '')",arrayOf(pkg,label))
                    }
                    db.execSQL("INSERT INTO meta VALUES('legacyExcluded','1')")
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
    }
    data class Filter(val id: Long,val kind: String,val pkg: String,val app: String,val value: String) {
        fun matches(n: Notice)=pkg==n.pkg && when(kind) {
            "app" -> true
            "body" -> value==n.body
            "channel" -> value==n.channelId
            else -> false
        }
    }
    fun filters(): List<Filter> = readableDatabase.rawQuery("SELECT id,kind,pkg,app,value FROM filters ORDER BY id DESC",null).use { c -> buildList { while(c.moveToNext()) add(Filter(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4))) } }
    fun isFiltered(n: Notice): Boolean = filters().any { it.matches(n) }
    fun addFilter(kind: String,pkg: String,app: String,value: String=""): Boolean = synchronized(lock) {
        require(kind in setOf("app","body","channel"))
        require(kind!="channel" || value.isNotBlank())
        writableDatabase.insertWithOnConflict("filters",null,ContentValues().apply { put("kind",kind); put("pkg",pkg); put("app",app); put("value",value) },SQLiteDatabase.CONFLICT_IGNORE)!=-1L
    }
    fun removeFilter(id: Long) = synchronized(lock) {
        // Forget the previous fingerprint so the next real update is collected after unblocking.
        writableDatabase.execSQL("DELETE FROM latest WHERE nkey IN (SELECT nkey FROM notices WHERE pkg IN (SELECT pkg FROM filters WHERE id=?))",arrayOf(id))
        writableDatabase.delete("filters","id=?",arrayOf(id.toString()))
    }
    private fun notice(c: Cursor) = Notice(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4),c.getString(5),c.getLong(6),c.getString(7),c.getInt(8)==1,c.getInt(9)==1,sourceTime=c.getLong(10),ongoing=c.getInt(11)==1,channelId=c.getString(12),forceKeep=c.getInt(13)==1)
    private fun readNotices(sql: String,args: Array<String>?=null): List<Notice> = readableDatabase.rawQuery(sql,args).use { c -> buildList { while(c.moveToNext()) add(notice(c)) } }
    fun visibleNotices(batch: Long): List<Notice> = readNotices("SELECT $columns FROM notices WHERE batch=? AND $visible ORDER BY id",arrayOf(batch.toString()))
    /** Claim and filter atomically. Later rule changes never mutate this already claimed list. */
    fun claimAnalysis(id: Long,autoRetry: Boolean=false): List<Notice>? = synchronized(lock) {
        val db=writableDatabase; db.beginTransaction()
        try {
            val from=if(autoRetry) "WAITING_RETRY" else "QUEUED"
            val to=if(autoRetry) "RETRY_ANALYZING" else "ANALYZING"
            val result=if(transition(id,from,to)) applyFeedback(visibleNotices(id),messageRules()) else null
            db.setTransactionSuccessful(); result
        } finally { db.endTransaction() }
    }
    fun removeLatest(key: String) = synchronized(lock) {
        writableDatabase.delete("latest","nkey=?",arrayOf(key))
        writableDatabase.delete("code_notifications","nkey=?",arrayOf(key))
        writableDatabase.execSQL("UPDATE watch_hits SET activeKey=NULL WHERE activeKey=?",arrayOf(key))
    }
    /** The listener's acceptance timestamp is chosen under the same lock as round closing. */
    fun collect(n: Notice): Boolean = synchronized(lock) { insert(n.copy(at=System.currentTimeMillis())) }
    fun insert(n: Notice): Boolean = accept(n,n,false).collected
    internal data class Intake(val collected: Boolean=false,val immediate: Long?=null,val urgentId: Long?=null)
    internal fun receive(notice: Notice,latest: Notice,enabled: Boolean,urgentNames: Set<String>?,
                         transcript: List<NotificationParser.ChatLine>): Intake = synchronized(lock) {
        accept(notice.copy(at=System.currentTimeMillis()),latest,enabled,urgentNames,transcript)
    }
    /** MessagingStyle may repeat a conversation's history even when only one line is new. */
    private fun inWindow(n: Notice,t: Timer,lines: List<NotificationParser.ChatLine>): Notice? {
        if(lines.none { it.time>0 }) return n
        val scope="roundId=? AND nkey=? AND batch IS NOT NULL"
        val args=arrayOf(t.roundId.toString(),n.key)
        val last=readableDatabase.rawQuery("SELECT MAX(sourceTime) FROM notices WHERE $scope",args)
            .use { it.moveToFirst(); it.getLong(0) }
        // Several updates can share a timestamp. Compare the actual lines at that boundary.
        val seen=if(last>0 && lines.any { it.time==last }) readableDatabase.rawQuery(
            "SELECT body FROM notices WHERE $scope AND sourceTime=?",args+last.toString()
        ).use { rows -> buildSet { while(rows.moveToNext()) addAll(rows.getString(0).lines()) } }
        else emptySet()
        val fresh=lines.filter { line ->
            line.time<=0 || line.time>=t.start && (line.time>last || line.time==last && line.text !in seen)
        }
        if(fresh.isEmpty()) return null
        val time=fresh.maxOf { it.time }.takeIf { it>0 } ?: n.sourceTime
        if(fresh.size==lines.size) return n.copy(sourceTime=time)
        // Collapsed previews and expanded text can still contain discarded lines.
        val body=fresh.joinToString("\n") { it.text }
        return n.copy(body=body,hidden=fresh.any { it.media } || NotificationCandidates.placeholder(body),sourceTime=time)
    }
    /** Deduplication, delivery and assignment to the round share a single transaction. */
    internal fun accept(incoming: Notice,latest: Notice,enabled: Boolean,urgentNames: Set<String>?=null,
                        transcript: List<NotificationParser.ChatLine> = emptyList()): Intake = transaction {
        advanceLocked(incoming.at)
        val t=timer()
        if(t.state !in setOf("RUNNING","PAUSED") || t.roundId==0L || incoming.at<t.start ||
            (t.state=="RUNNING" && incoming.at>=t.end)) return@transaction Intake()
        val notice=inWindow(incoming,t,transcript) ?: return@transaction Intake()
        if(isFiltered(notice)) return@transaction Intake()
        val db=writableDatabase
        val prev=db.rawQuery("SELECT fingerprint FROM latest WHERE nkey=?",arrayOf(notice.key)).use { if(it.moveToFirst()) it.getString(0) else null }
        val fingerprint=notice.fingerprint()
        if(prev==fingerprint) return@transaction Intake()
        val current=latest.copy(at=notice.at)
        val previous=previousHit(notice.key)
        val watch=if(enabled) focusWatch(notice.at)?.takeIf {
            it.accepts(current,t.start) && !isFiltered(current) && applyFeedback(listOf(current),messageRules()).isNotEmpty()
        } else null
        val urgent=enabled && urgentNames!=null && watch==null && t.state=="RUNNING" &&
            (current.sourceTime<=0 || current.sourceTime>=t.start) && !isFiltered(current) &&
            Urgency.candidate(current,t.end,current.priority(urgentNames)) &&
            applyFeedback(listOf(current),messageRules()).isNotEmpty()
        val signature=if(watch!=null || urgent || !previous.isNullOrEmpty()) current.copy(sourceTime=0).fingerprint() else ""
        if(!previous.isNullOrEmpty() && previous==signature) return@transaction Intake()
        // A previous muted line inside an expanded conversation must not silence a new reply.
        val keywordRule=current.body!=notice.body && db.rawQuery("""SELECT 1 FROM message_rules
            WHERE pkg=? AND (keywords!='' OR action='MENTIONS') AND (expiresAt=0 OR expiresAt>?) LIMIT 1""",
            arrayOf(notice.pkg,notice.at.toString())).use { it.moveToFirst() }
        val n=if(watch!=null || urgent || previous!=null || keywordRule) current else notice
        if(n!==notice && isFiltered(n)) return@transaction Intake()
        val v=ContentValues().apply {
            put("nkey",n.key); put("pkg",n.pkg); put("app",n.app); put("title",n.title); put("body",n.body)
            put("ongoing",if(n.ongoing) 1 else 0); put("channelId",n.channelId); put("sourceTime",n.sourceTime); put("at",n.at); put("kind",n.kind); put("hidden",if(n.hidden) 1 else 0); put("summary",if(n.summary) 1 else 0); put("fingerprint",fingerprint); put("roundId",t.roundId)
        }
        val id=db.insertOrThrow("notices",null,v)
        db.execSQL("INSERT OR REPLACE INTO latest(nkey,fingerprint) VALUES(?,?)",arrayOf(n.key,fingerprint))
        if(previous!=null) advanceHit(n.key,watch!=null || urgent)
        // Keep the notice in the ordinary round until the model explicitly confirms urgency.
        if(urgent) db.execSQL("INSERT INTO watch_hits(noticeId,activeKey,signature,urgent) VALUES(?,?,?,1)",arrayOf(id,n.key,signature))
        val immediate=if(watch!=null) recordHit(id,n,signature,t.roundId,
            if(watch.immediate) watch.text(n) else null,focusTarget()) else null
        if(immediate!=null) revision++
        Intake(true,immediate,if(urgent) id else null)
    }
    /** The model is called outside the transaction. Repeat the claim check after it returns. */
    internal fun pendingUrgent(id: Long,t: Timer,now: Long,priorityNames: Set<String>): Notice? {
        if(t.state!="RUNNING" || t.end<=now) return null
        val n=readNotices("""SELECT $columns FROM notices WHERE id=? AND roundId=? AND batch IS NULL AND $visible
            AND EXISTS(SELECT 1 FROM watch_hits WHERE noticeId=notices.id AND urgent=1 AND batchId IS NULL)""",
            arrayOf(id.toString(),t.roundId.toString())).singleOrNull() ?: return null
        if(!Urgency.candidate(n,t.end,n.priority(priorityNames))) return null
        return applyFeedback(listOf(n),messageRules()).singleOrNull()
    }
    internal fun confirmUrgent(id: Long,token: Long,now: Long,priorityNames: Set<String>): Long? = transaction {
        val t=timer()
        if(t.token!=token) return@transaction null
        val n=pendingUrgent(id,t,now,priorityNames) ?: return@transaction null
        val batch=makeDirectBatch(id,t.roundId,now,n.directText(),focusTarget())
        writableDatabase.execSQL("UPDATE watch_hits SET batchId=? WHERE noticeId=? AND urgent=1",arrayOf(batch,id))
        revision++
        batch
    }
    /** A confirmed alert can sit in the system queue after the model finishes. */
    internal fun claimDelivery(b: Batch,manual: Boolean,now: Long=System.currentTimeMillis()): Boolean {
        if(!b.urgentNow || manual) return transition(b.id,"READY","SENDING")
        return transaction {
            if(!transition(b.id,"READY","SENDING")) return@transaction false
            val t=timer()
            val blocked=applyFeedback(visibleNotices(b.id),messageRules()).isEmpty()
            val paused=t.state=="PAUSED" && t.roundId==b.roundId && !t.due(now)
            if(!blocked && !paused) return@transaction true
            if(!deferUrgent(b.id,now)) transition(b.id,"SENDING","EMPTY",message="",ids="")
            false
        }
    }

    /** Only a definite failure can return to an open round. Unknown Feishu delivery stays reviewable. */
    internal fun deferUrgent(batchId: Long,now: Long=System.currentTimeMillis()): Boolean=transaction {
        val b=get(batchId) ?: return@transaction false
        val t=timer()
        if(!b.urgentNow || b.state!="SENDING" || t.roundId!=b.roundId || t.due(now)) return@transaction false
        writableDatabase.execSQL("UPDATE notices SET batch=NULL WHERE batch=?",arrayOf(batchId))
        writableDatabase.execSQL("UPDATE watch_hits SET batchId=NULL WHERE batchId=?",arrayOf(batchId))
        writableDatabase.delete("batches","id=?",arrayOf(batchId.toString()))
        revision++
        true
    }
    /** Codes get their own ready-to-send record; the active focus window is never changed. */
    fun queueCode(n: Notice,code: String,language: UiLanguage): Long? = transaction {
        if(isFiltered(n) || n.summary || n.hidden) return@transaction null
        val key=VerificationCodes.key(n.pkg,code,n.title,n.body)
        val sourceTime=n.sourceTime.takeIf { it>0 } ?: n.at
        // A live notification can update its display text without becoming a new code.
        val active=readableDatabase.rawQuery("SELECT b.id FROM code_notifications c JOIN batches b ON b.id=c.batchId WHERE c.nkey=? AND b.created<=? AND b.created>?",arrayOf(n.key,sourceTime.toString(),(sourceTime-VerificationCodes.MAX_AGE_MS).toString())).use { if(it.moveToFirst()) it.getLong(0) else null }
        if(active!=null && notices(active).any { it.title==n.title && VerificationCodes.extract(it.title,it.body)==code }) return@transaction active
        val old=writableDatabase.rawQuery("SELECT id FROM batches WHERE instantKey=? AND created<=? AND created>? ORDER BY id DESC LIMIT 1",arrayOf(key,sourceTime.toString(),(sourceTime-VerificationCodes.MAX_AGE_MS).toString())).use { if(it.moveToFirst()) it.getLong(0) else null }
        if(old!=null) {
            writableDatabase.execSQL("INSERT OR REPLACE INTO code_notifications VALUES(?,?)",arrayOf(n.key,old))
            return@transaction old
        }
        val id=writableDatabase.insertOrThrow("batches",null,ContentValues().apply {
            put("state","READY"); put("created",sourceTime); put("target","FEISHU")
            put("instantKey",key); put("message",VerificationCodes.message(n,code,language))
        })
        writableDatabase.insertOrThrow("notices",null,ContentValues().apply {
            put("nkey",n.key); put("pkg",n.pkg); put("app",n.app); put("title",n.title); put("body",n.body)
            put("at",n.at); put("kind",n.kind); put("hidden",0); put("summary",0)
            put("sourceTime",n.sourceTime); put("channelId",n.channelId); put("fingerprint",n.fingerprint()); put("batch",id)
        })
        writableDatabase.execSQL("INSERT OR REPLACE INTO code_notifications VALUES(?,?)",arrayOf(n.key,id))
        id
    }
    private val batchColumns="b.id,b.state,b.created,b.message,b.error,b.ids,b.target,b.roundId,COALESCE(r.startAt,0),COALESCE(r.endAt,0),COALESCE(r.mode,'SINGLE'),b.instantKey,"+
        "COALESCE((SELECT 1+urgent FROM watch_hits WHERE batchId=b.id),0)"
    private val batchJoin="batches b LEFT JOIN focus_rounds r ON r.id=b.roundId"
    private fun batch(c: Cursor)=Batch(c.getLong(0),c.getString(1),c.getLong(2),c.getString(3),c.getString(4),c.getString(5),DeliveryTarget.fromStored(c.getString(6)),c.getLong(7),c.getLong(8),c.getLong(9),FocusMode.fromStored(c.getString(10)),c.getString(11),c.getInt(12)==1,c.getInt(12)==2)
    data class FocusCheck(val at: Long, val count: Int, val batch: Batch?)
    /** An empty round is still a check, never a network job. Instant codes use a separate route. */
    fun lastFocusCheck(): FocusCheck? = synchronized(lock) {
        val emptyAt=readableDatabase.rawQuery("SELECT value FROM meta WHERE name='lastEmptyCheck'",null)
            .use { if(it.moveToFirst()) it.getLong(0) else 0L }
        val latest=readableDatabase.rawQuery(
            "SELECT $batchColumns,(SELECT COUNT(*) FROM notices WHERE batch=b.id) AS noticeCount FROM $batchJoin WHERE b.instantKey='' AND NOT EXISTS (SELECT 1 FROM watch_hits WHERE batchId=b.id) ORDER BY b.id DESC LIMIT 1",null
        ).use { if(it.moveToFirst()) FocusCheck(it.getLong(2),it.getInt(it.getColumnIndexOrThrow("noticeCount")),batch(it)) else null }
        if(emptyAt>(latest?.at ?: 0L)) FocusCheck(emptyAt,0,null) else latest
    }
    private val needsReview="b.instantKey='' AND b.reviewed=0 AND b.state IN ('FAILED','SEND_FAILED','UNCERTAIN','WAITING_RETRY')"
    data class FocusReport(val latest: FocusCheck?, val issue: Batch?, val count: Int, val gapAt: Long?, val busy: Boolean) {
        val status: String get() = issue?.state ?: if(gapAt!=null) "GAP" else when(latest?.batch?.state) {
            "DONE" -> "DONE"
            "EMPTY" -> "EMPTY"
            null -> if(latest==null) "" else "NO_NEW"
            else -> ""
        }
    }
    /** The newest check, outstanding actions and live work are independent. History has a display limit. */
    fun focusReport(): FocusReport = synchronized(lock) {
        val (count,id)=readableDatabase.rawQuery("""
            SELECT COUNT(*),COALESCE(MAX(CASE WHEN b.state!='WAITING_RETRY' THEN b.id END),MAX(b.id))
            FROM batches b WHERE $needsReview
        """,null).use { it.moveToFirst(); it.getInt(0) to it.getLong(1) }
        val gap=readableDatabase.rawQuery("SELECT value FROM meta WHERE name='listenerGap'",null)
            .use { if(it.moveToFirst()) it.getLong(0) else null }
        val busy=readableDatabase.rawQuery("""
            SELECT 1 FROM batches b WHERE instantKey='' AND state IN ('QUEUED','ANALYZING','RETRY_ANALYZING','READY','SENDING')
            AND NOT EXISTS (SELECT 1 FROM watch_hits WHERE batchId=b.id) LIMIT 1
        """,null).use { it.moveToFirst() }
        FocusReport(lastFocusCheck(),if(count>0) get(id) else null,count,gap,busy)
    }
    fun pendingReview()=readBatches("SELECT $batchColumns FROM $batchJoin WHERE $needsReview ORDER BY b.id DESC")
    fun markReviewed(id: Long) = synchronized(lock) {
        writableDatabase.execSQL("UPDATE batches SET reviewed=1 WHERE id=? AND state IN ('FAILED','SEND_FAILED','UNCERTAIN')",arrayOf(id))
        revision++
    }
    /** Only record observed loss of the listener during an open collection window. */
    fun listenerInterrupted(now: Long=System.currentTimeMillis()) = synchronized(lock) {
        val t=timer()
        if(t.state!="IDLE" && now<t.sessionEnd) {
            writableDatabase.execSQL("INSERT OR REPLACE INTO meta(name,value) VALUES('listenerGap',?)",arrayOf(now.toString()))
            revision++
        }
    }
    fun acknowledgeGap(at: Long) = synchronized(lock) {
        writableDatabase.delete("meta","name='listenerGap' AND value=?",arrayOf(at.toString()))
        revision++
    }
    fun batches(): List<Batch> = readBatches("SELECT $batchColumns FROM $batchJoin ORDER BY b.id DESC LIMIT 80")
    fun hasPendingSummary(roundId: Long): Boolean = readableDatabase.rawQuery(
        """SELECT 1 FROM batches b WHERE roundId=? AND state IN
           ('QUEUED','ANALYZING','WAITING_RETRY','RETRY_ANALYZING','READY','SENDING')
           AND NOT EXISTS (SELECT 1 FROM watch_hits WHERE batchId=b.id) LIMIT 1""",
        arrayOf(roundId.toString())
    ).use { it.moveToFirst() }
    fun claimableBatches(): List<Batch> = readBatches("SELECT $batchColumns FROM $batchJoin WHERE b.state IN ('QUEUED','WAITING_RETRY','READY') ORDER BY b.id")
    private fun readBatches(sql: String)=readableDatabase.rawQuery(sql,null).use { c -> buildList { while(c.moveToNext()) add(batch(c)) } }
    fun feishuEchoes(): List<String> = readableDatabase.rawQuery("SELECT message FROM batches WHERE target='FEISHU' AND state IN ('SENDING','DONE','UNCERTAIN') AND message<>''",null).use { c -> buildList { while(c.moveToNext()) add(c.getString(0)) } }
    fun get(id: Long): Batch? = readableDatabase.rawQuery("SELECT $batchColumns FROM $batchJoin WHERE b.id=?",arrayOf(id.toString())).use { if(it.moveToFirst()) batch(it) else null }
    /** Only current-round unassigned notices can enter a manual analysis. Failed older batches never block it. */
    fun createBatch(now: Long=System.currentTimeMillis(),expectedToken: Long?=null): Long? = transaction {
        advanceLocked(now)
        val t=timer()
        if(expectedToken!=null && t.token!=expectedToken) return@transaction null
        if(t.state !in setOf("RUNNING","PAUSED")) return@transaction null
        snapshotLocked(t.roundId,now) ?: writableDatabase.rawQuery("SELECT id FROM batches WHERE roundId=? AND state IN ('QUEUED','ANALYZING','WAITING_RETRY','RETRY_ANALYZING') ORDER BY id DESC LIMIT 1",arrayOf(t.roundId.toString())).use { if(it.moveToFirst()) it.getLong(0) else null }
    }
    fun focusTarget()=activePreset()?.target ?: targetProvider()
    private fun snapshotLocked(round: Long,now: Long): Long? {
        val db=writableDatabase
        val has=db.rawQuery("SELECT 1 FROM notices WHERE roundId=? AND batch IS NULL AND $visible LIMIT 1",arrayOf(round.toString())).use { it.moveToFirst() }
        if(!has) return null
        val id=db.insertOrThrow("batches",null,ContentValues().apply { put("state","QUEUED"); put("created",now); put("target",focusTarget().name); put("roundId",round) })
        db.execSQL("UPDATE notices SET batch=? WHERE roundId=? AND batch IS NULL",arrayOf(id,round))
        revision++
        return id
    }
    fun noticeCount(batch: Long,visibleOnly: Boolean=false): Int {
        val condition=if(visibleOnly) " AND $visible" else ""
        return readableDatabase.rawQuery("SELECT COUNT(*) FROM notices WHERE batch=?$condition",arrayOf(batch.toString()))
            .use { it.moveToFirst(); it.getInt(0) }
    }
    fun notices(batch: Long): List<Notice> = readNotices("SELECT $columns FROM notices WHERE batch=? ORDER BY id",arrayOf(batch.toString()))
    fun transition(id: Long, from: String, to: String, message: String?=null, error: String="", ids: String?=null): Boolean = synchronized(lock) {
        val v=ContentValues().apply { if(to=="DONE") put("deliveredAt",System.currentTimeMillis()); put("state",to); put("error",error); message?.let { put("message",it) }; ids?.let { put("ids",it) } }
        (writableDatabase.update("batches",v,"id=? AND state=?",arrayOf(id.toString(),from))==1).also { if(it) revision++ }
    }
    fun retry(id: Long,target: DeliveryTarget?=null): Boolean = synchronized(lock) {
        val b=get(id) ?: return@synchronized false
        if((b.direct || b.instantKey.isNotEmpty()) && target!=null && target!=b.target) return@synchronized false
        val next=when(b.state) { "FAILED" -> "QUEUED"; "SEND_FAILED","UNCERTAIN" -> "READY"; else -> return@synchronized false }
        val values=ContentValues().apply { put("state",next); put("error",""); put("reviewed",0); if(target!=null) put("target",target.name) }
        (writableDatabase.update("batches",values,"id=? AND state=?",arrayOf(id.toString(),b.state))==1).also { if(it) revision++ }
    }
    fun recover() = synchronized(lock) {
        writableDatabase.execSQL("UPDATE batches SET state='WAITING_RETRY' WHERE state='RETRY_ANALYZING'")
        writableDatabase.execSQL("UPDATE batches SET state='FAILED', error='@error:ANALYSIS_INTERRUPTED' WHERE state='ANALYZING'")
        writableDatabase.execSQL("UPDATE batches SET state='UNCERTAIN', error='@error:SEND_UNCERTAIN' WHERE state='SENDING' AND target='FEISHU'")
        writableDatabase.execSQL("UPDATE batches SET state='SEND_FAILED', error='@error:LOCAL_INTERRUPTED' WHERE state='SENDING' AND target='LOCAL'")
    }
    fun pendingCount(): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM notices WHERE roundId=(SELECT roundId FROM timer WHERE id=1 AND state IN ('RUNNING','PAUSED')) AND batch IS NULL AND $visible",null).use { it.moveToFirst(); it.getLong(0) }
    fun apps(): List<Pair<String,String>> = readableDatabase.rawQuery("SELECT pkg,MAX(app) FROM notices GROUP BY pkg ORDER BY MAX(app)",null).use { c -> buildList { while(c.moveToNext()) add(c.getString(0) to c.getString(1)) } }
    fun prune() = synchronized(lock) {
        val cutoff=System.currentTimeMillis()-30L*24*60*60*1000
        writableDatabase.execSQL("DELETE FROM focus_spans WHERE endAt>0 AND endAt<?",arrayOf(cutoff))
        writableDatabase.execSQL("DELETE FROM meta WHERE name GLOB 'relaySeen/*' AND CAST(value AS INTEGER)<?",arrayOf(cutoff-86400000L))
        writableDatabase.execSQL("DELETE FROM focus_finishes WHERE lastAt<?",arrayOf(cutoff))
        writableDatabase.execSQL("DELETE FROM meta WHERE name IN ('lastEmptyCheck','listenerGap') AND CAST(value AS INTEGER)<?",arrayOf(cutoff))
        writableDatabase.execSQL("DELETE FROM notices WHERE batch IN (SELECT id FROM batches WHERE state IN ('DONE','EMPTY') AND created<?)",arrayOf(cutoff))
        writableDatabase.execSQL("DELETE FROM batches WHERE state IN ('DONE','EMPTY') AND created<?",arrayOf(cutoff))
        writableDatabase.execSQL("DELETE FROM meta WHERE name GLOB 'briefDraft/*' AND name NOT IN (SELECT 'briefDraft/'||id FROM batches)")
        writableDatabase.execSQL("DELETE FROM code_notifications WHERE batchId NOT IN (SELECT id FROM batches)")
        writableDatabase.execSQL("DELETE FROM watch_hits WHERE noticeId NOT IN (SELECT id FROM notices)")
        writableDatabase.execSQL("DELETE FROM reminder_feedback WHERE noticeId NOT IN (SELECT id FROM notices)")
        writableDatabase.execSQL("DELETE FROM focus_watch WHERE expiresAt>0 AND expiresAt<=?",arrayOf(System.currentTimeMillis()))
        writableDatabase.execSQL("DELETE FROM message_rules WHERE expiresAt>0 AND expiresAt<?",arrayOf(cutoff))
        writableDatabase.execSQL("DELETE FROM focus_rounds WHERE closed=1 AND NOT EXISTS (SELECT 1 FROM batches WHERE roundId=focus_rounds.id)")
    }
    fun clear(): Boolean = synchronized(lock) {
        val busy=readableDatabase.rawQuery("SELECT 1 FROM batches WHERE state IN ('ANALYZING','RETRY_ANALYZING','SENDING') LIMIT 1",null).use { it.moveToFirst() }
        if(busy) return@synchronized false
        writableDatabase.beginTransaction()
        try {
            clearReview(System.currentTimeMillis())
            writableDatabase.execSQL("DELETE FROM meta WHERE name GLOB 'briefDraft/*'")
            writableDatabase.execSQL("DELETE FROM reminder_feedback")
            writableDatabase.execSQL("DELETE FROM meta WHERE name IN ('lastEmptyCheck','listenerGap')"); writableDatabase.execSQL("DELETE FROM watch_hits"); writableDatabase.execSQL("DELETE FROM code_notifications"); writableDatabase.execSQL("DELETE FROM notices"); writableDatabase.execSQL("DELETE FROM latest"); writableDatabase.execSQL("DELETE FROM batches"); writableDatabase.execSQL("DELETE FROM focus_rounds WHERE id<>(SELECT roundId FROM timer WHERE id=1)"); writableDatabase.setTransactionSuccessful() } finally { writableDatabase.endTransaction() }; true
    }
    data class Timer(val state: String,val end: Long,val remaining: Long,val token: Long,val start: Long=0,val mode: FocusMode=FocusMode.SINGLE,val interval: Long=1500000,val roundId: Long=0,
        val completedRounds: Long=0,val noteIndex: Int=-1,val maxRounds: Long=0,val stopAt: Long=0,
        val clipped: Long=0) {
        val alarmAt get()=when(state) { "RUNNING" -> end; "PAUSED" -> stopAt; else -> 0L }
        val sessionEnd: Long get()=when {
            stopAt>0 -> stopAt
            state=="PAUSED" -> Long.MAX_VALUE
            mode==FocusMode.SINGLE -> end
            maxRounds>0 -> end+(maxRounds-completedRounds-1).coerceAtLeast(0)*interval.coerceAtLeast(60_000L)
            else -> Long.MAX_VALUE
        }
        fun due(now: Long)=alarmAt>0 && alarmAt<=now
        // Preserve any unelapsed portion cut off by the deadline, in case it is later removed.
        fun withRemaining(now: Long,duration: Long): Timer {
            val actual=if(stopAt==0L) duration else minOf(duration,(stopAt-now).coerceAtLeast(0))
            return copy(end=if(state=="RUNNING") now+actual else 0,remaining=actual,clipped=duration-actual)
        }
    }
    fun timer(): Timer = readableDatabase.rawQuery("SELECT state,endAt,remaining,token,startAt,mode,intervalMs,roundId,completedRounds,noteIndex,maxRounds,stopAt,clipped FROM timer WHERE id=1",null).use { it.moveToFirst(); Timer(it.getString(0),it.getLong(1),it.getLong(2),it.getLong(3),it.getLong(4),FocusMode.fromStored(it.getString(5)),it.getLong(6),it.getLong(7),it.getLong(8),it.getInt(9),it.getLong(10),it.getLong(11),it.getLong(12)) }
    internal var receivingRelay=false
    private var relayChanged=false
    private fun writeTimer(t: Timer,at:Long) {
        if(!receivingRelay && databaseName=="inbox.db" && DesktopLink.enabled(appContext) &&
            !appContext.planPrefs().getBoolean("oldServer",false) &&
            Settings(appContext).paired && value("desktopSession")==null && publishTimer(timer(),t,at)) {
            relayChanged=true
        }
        if(t.state=="IDLE") writableDatabase.delete("meta","name='desktopSession'",null)
        writableDatabase.execSQL("UPDATE timer SET state=?,endAt=?,remaining=?,token=?,startAt=?,mode=?,intervalMs=?,roundId=?,completedRounds=?,noteIndex=?,maxRounds=?,stopAt=?,clipped=? WHERE id=1",arrayOf(t.state,t.end,t.remaining,t.token,t.start,t.mode.name,t.interval,t.roundId,t.completedRounds,t.noteIndex,t.maxRounds,t.stopAt,t.clipped)) }
    private fun nextToken(t: Timer,now: Long)=maxOf(now,t.token+1)
    // Commit the draw in the same transaction as its timer, including widget and alarm starts.
    private fun nextNote(db: SQLiteDatabase, previous: Int): Int {
        val state = db.rawQuery("SELECT value FROM meta WHERE name='roundNotes'", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        val draw = RoundNotes.next(previous, state)
        db.execSQL("INSERT OR REPLACE INTO meta(name,value) VALUES('roundNotes',?)", arrayOf(draw.state))
        return draw.index
    }
    private fun newRound(start: Long,end: Long,mode: FocusMode,interval: Long): Long = writableDatabase.insertOrThrow("focus_rounds",null,ContentValues().apply { put("startAt",start); put("endAt",end); put("mode",mode.name); put("intervalMs",interval) })
    internal fun <T> transaction(action: ()->T): T = synchronized(lock) {
        val db=writableDatabase; db.beginTransaction()
        try { val result=action(); db.setTransactionSuccessful(); result } finally {
            db.endTransaction()
            if(relayChanged && !db.inTransaction()) {
                relayChanged=false
                pushRelay(appContext)
            }
        }
    }
    fun startFocus(minutes: Int,mode: FocusMode,now: Long=System.currentTimeMillis(),preset: FocusPreset?=null,limit: FocusLimit=preset?.limit ?: FocusLimit(),
                   expectedToken: Long?=null): Timer = transaction {
        require(preset==null || (preset.minutes==minutes && preset.mode==mode))
        require(minutes in 1..180)
        val before=timer()
        val t=if(before.due(now)) { advanceLocked(now); timer() } else before
        // A stale Resume must not turn into Start after the deadline.
        if((expectedToken!=null && t.token!=expectedToken) || (before.state=="PAUSED" && t.state=="IDLE")) return@transaction t
        if(t.state=="RUNNING" || (preset!=null && t.state=="PAUSED")) return@transaction t
        if(t.state=="PAUSED") {
            val resumed=t.copy(state="RUNNING",token=nextToken(t,now)).withRemaining(now,t.remaining+t.clipped)
            writableDatabase.execSQL("UPDATE focus_rounds SET endAt=? WHERE id=?",arrayOf(resumed.end,t.roundId))
            beginSpan(now)
            focusChanged(TaskAction.RESUME,now)
            writeTimer(resumed,now); return@transaction resumed
        }
        writableDatabase.execSQL("DELETE FROM notices WHERE batch IS NULL")
        writableDatabase.execSQL("DELETE FROM latest")
        writableDatabase.execSQL("UPDATE watch_hits SET activeKey=NULL WHERE activeKey IS NOT NULL")
        setActivePreset(preset)
        val task=if(taskOwned()) book(dayOf(now)).current else null
        set("currentNote",when {
            task!=null -> workKey(task.project,task.label)
            preset!=null -> workKey("preset",preset.id.toString())
            else -> workKey("free","")
        })
        val duration=minutes*60_000L
        val bound=if(mode==FocusMode.LOOP) limit else FocusLimit()
        val session=Timer("RUNNING",0,duration,nextToken(t,now),now,mode,duration,noteIndex=nextNote(writableDatabase,t.noteIndex),
            maxRounds=bound.rounds.toLong(),stopAt=bound.deadline(now)).withRemaining(now,duration)
        val started=session.copy(roundId=newRound(now,session.end,mode,duration))
        beginSpan(now)
        writeTimer(started,now); started
    }
    internal fun alignRelayTimer(interval:Long,mode:FocusMode,left:Long,deadline:Long,rounds:Long,now:Long) {
        val t=timer()
        val max=if(mode==FocusMode.LOOP && rounds>0) t.completedRounds+rounds else 0L
        val next=t.copy(token=nextToken(t,now),mode=mode,interval=interval,stopAt=deadline,maxRounds=max)
            .withRemaining(now,left)
        writableDatabase.execSQL("UPDATE focus_rounds SET mode=?,intervalMs=?,endAt=? WHERE id=?",
            arrayOf(mode.name,interval,next.end,next.roundId))
        writeTimer(next,now)
    }
    internal fun alignDesktopTimer(edge:Long,now:Long) {
        val t=timer()
        val span=Math.floorMod(edge-now-1,t.interval)+1
        val next=t.copy(token=nextToken(t,now)).withRemaining(now,span)
        writableDatabase.execSQL("UPDATE focus_rounds SET endAt=? WHERE id=?",arrayOf(next.end,next.roundId))
        writeTimer(next,now)
    }

    /** Change how this round ends without resetting its clock or moving its notices. */
    fun changeFocusMode(mode: FocusMode,now: Long=System.currentTimeMillis(),limit: FocusLimit?=null): Timer = transaction {
        advanceLocked(now)
        val t=timer()
        if(t.state !in setOf("RUNNING","PAUSED")) return@transaction t
        if(t.mode==mode && limit==null) return@transaction t
        val bound=if(mode==FocusMode.LOOP && limit!=null) limit else FocusLimit()
        val total=if(bound.rounds>0) t.completedRounds+bound.rounds else 0L
        val duration=(if(t.state=="RUNNING") t.end-now else t.remaining)+t.clipped
        val next=t.copy(mode=mode,maxRounds=total,stopAt=bound.deadline(now)).withRemaining(now,duration)
        val changed=if(next.alarmAt!=t.alarmAt) next.copy(token=nextToken(t,now))
            else if(next.end==t.end && next.clipped==t.clipped) next.copy(remaining=t.remaining) else next
        writableDatabase.execSQL("UPDATE focus_rounds SET mode=?,endAt=? WHERE id=?",arrayOf(mode.name,changed.end,t.roundId))
        writeTimer(changed,now); changed
    }
    fun pauseFocus(now: Long=System.currentTimeMillis(),expectedToken: Long?=null): Timer = transaction {
        advanceLocked(now)
        val t=timer()
        if(expectedToken!=null && t.token!=expectedToken) return@transaction t
        if(t.state!="RUNNING") return@transaction t
        val paused=t.copy(state="PAUSED",end=0,remaining=(t.end-now).coerceAtLeast(0),token=nextToken(t,now))
        writableDatabase.execSQL("UPDATE focus_rounds SET endAt=0 WHERE id=?",arrayOf(t.roundId))
        endSpan(now)
        focusChanged(TaskAction.PAUSE,now)
        writeTimer(paused,now); paused
    }
    fun stopFocus(now: Long=System.currentTimeMillis(),expectedToken: Long?=null): Boolean = transaction {
        advanceLocked(now)
        val t=timer()
        if(expectedToken!=null && t.token!=expectedToken) return@transaction false
        if(t.state !in setOf("RUNNING","PAUSED")) return@transaction false
        closeRound(t,now)
        focusChanged(TaskAction.STOP,now)
        endSpan(now)
        skipOccupiedStarts(now)
        setActivePreset(null)
        writeTimer(t.copy(state="IDLE",end=0,remaining=0,token=nextToken(t,now),roundId=0,start=0,maxRounds=0,stopAt=0,clipped=0),now)
        true
    }
    private fun closeRound(t: Timer,end: Long) {
        snapshotLocked(t.roundId,end)
        writableDatabase.execSQL("UPDATE focus_rounds SET endAt=?,closed=1 WHERE id=?",arrayOf(end,t.roundId))
        // Excluded, never analyzed records need no historical cache after their collection window closes.
        writableDatabase.execSQL("DELETE FROM notices WHERE roundId=? AND batch IS NULL",arrayOf(t.roundId))
        val removed=writableDatabase.delete("focus_rounds","id=? AND NOT EXISTS (SELECT 1 FROM batches WHERE roundId=focus_rounds.id)",
            arrayOf(t.roundId.toString()))
        if(removed>0 || !readableDatabase.rawQuery("""SELECT 1 FROM batches b WHERE b.roundId=?
            AND NOT EXISTS (SELECT 1 FROM watch_hits WHERE batchId=b.id) LIMIT 1""",arrayOf(t.roundId.toString())).use { it.moveToFirst() })
            recordEmpty(end)
        writableDatabase.delete("focus_watch","expiresAt=0 OR expiresAt<=?",arrayOf(end.toString()))
        // The same system notification can retain an expanded transcript across automatic rounds.
        writableDatabase.execSQL("DELETE FROM latest")
    }
    private fun recordEmpty(end: Long) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO meta(name,value) VALUES('lastEmptyCheck',?)",arrayOf(end.toString()))
        revision++
    }
    private fun advanceLocked(now: Long): Boolean {
        val t=timer()
        if(!t.due(now)) return false
        val end=t.alarmAt
        closeRound(t,end)
        // A late callback can span several empty intervals. Never count time beyond the true limit.
        val interval=t.interval.coerceAtLeast(60_000L)
        val done=t.completedRounds+1
        val boundary=t.sessionEnd
        val finished=now>=boundary
        val skipped=if(finished) (boundary-end+interval-1)/interval else (now-end)/interval
        val start=if(finished) boundary else end+skipped*interval
        if(skipped>0) {
            recordEmpty(start)
            writableDatabase.delete("focus_watch","expiresAt>0 AND expiresAt<=?",arrayOf(start.toString()))
        }
        recordFinishes(end,start,interval,1+skipped)
        if(finished) {
            focusChanged(TaskAction.STOP,boundary)
            endSpan(boundary)
            skipOccupiedStarts(boundary)
            setActivePreset(null)
            writeTimer(t.copy(state="IDLE",end=0,remaining=0,token=nextToken(t,now),start=0,roundId=0,
                completedRounds=done+skipped,maxRounds=0,stopAt=0,clipped=0),boundary)
        } else {
            val next=t.copy(start=start,token=nextToken(t,now),completedRounds=done+skipped,
                noteIndex=nextNote(writableDatabase,t.noteIndex)).withRemaining(now,start+interval-now)
            writeTimer(next.copy(roundId=newRound(start,next.end,t.mode,interval)),now)
        }
        return true
    }
    fun advanceTimer(token: Long?=null,now: Long=System.currentTimeMillis()): Boolean = transaction {
        if(token!=null && timer().token!=token) false else advanceLocked(now)
    }
    fun adjustRemaining(minutes: Int,now: Long=System.currentTimeMillis()): Timer? = transaction {
        require(minutes in 1..180)
        advanceLocked(now)
        val t=timer()
        if(t.state !in setOf("RUNNING","PAUSED")) return@transaction null
        val duration=minutes*60_000L
        val next=t.copy(token=nextToken(t,now)).withRemaining(now,duration)
        writableDatabase.execSQL("UPDATE focus_rounds SET endAt=? WHERE id=?",arrayOf(next.end,t.roundId))
        writeTimer(next,now); next
    }
    fun previewSample(): List<Notice> = readNotices("""SELECT $columns FROM notices
        WHERE (batch IS NULL OR batch IN (SELECT id FROM batches WHERE instantKey='')) AND $visible
        ORDER BY id DESC LIMIT 100""")
    fun recent(): List<Notice> = readNotices("SELECT $columns FROM notices WHERE $visible ORDER BY id DESC LIMIT 120")
}
