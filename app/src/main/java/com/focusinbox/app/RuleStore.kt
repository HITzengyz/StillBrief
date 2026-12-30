package com.focusinbox.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

internal fun createMessageRules(db: SQLiteDatabase) {
    db.execSQL("""CREATE TABLE message_rules(id INTEGER PRIMARY KEY AUTOINCREMENT,
        pkg TEXT NOT NULL,app TEXT NOT NULL,title TEXT NOT NULL,keywords TEXT NOT NULL,
        action TEXT NOT NULL,startsAt INTEGER NOT NULL,expiresAt INTEGER NOT NULL,
        UNIQUE(pkg,title,keywords,expiresAt))""")
}

internal fun Store.saveRule(rule: MessageRule): Long = transaction {
    val m=rule.match
    require(m.valid && m.pkg.isNotBlank())
    // Saving an opposite permanent choice for the same scope replaces it. Today is an overlay.
    val values=ContentValues().apply {
        put("pkg",m.pkg); put("app",m.app); put("title",m.title.trim())
        put("keywords",m.words.sorted().joinToString(","))
        put("action",rule.action.name); put("startsAt",rule.startsAt); put("expiresAt",rule.expiresAt)
    }
    writableDatabase.replaceOrThrow("message_rules",null,values)
}

internal fun Store.removeRule(id: Long)=transaction {
    writableDatabase.delete("message_rules","id=?",arrayOf(id.toString()))
}

// Keep yesterday's choice for delayed analysis. The settings page only lists currently active rules.
internal fun Store.messageRules(): List<MessageRule> = readableDatabase.rawQuery("""
    SELECT pkg,app,title,keywords,action,id,startsAt,expiresAt FROM message_rules
    ORDER BY (expiresAt>0) DESC,id DESC
""",null).use { c ->
    buildList {
        while(c.moveToNext()) {
            val match=NoticeMatch(c.getString(0),c.getString(1),c.getString(2),c.getString(3))
            add(MessageRule(match,Feedback.valueOf(c.getString(4)),c.getLong(5),c.getLong(6),c.getLong(7)))
        }
    }
}
