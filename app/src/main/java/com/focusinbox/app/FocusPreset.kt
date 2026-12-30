package com.focusinbox.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase

data class FocusPreset(val id: Long,val name: String,val minutes: Int,val mode: FocusMode,val target: DeliveryTarget) {
    fun title(context: Context): String = name.ifBlank {
        context.getString(when(id) {
            1L -> R.string.preset_read
            2L -> R.string.preset_write
            3L -> R.string.preset_work
            else -> R.string.preset_deep
        })
    }
    // An old launcher button must not start a changed route, interval or mode.
    val actionKey get()="$id-$minutes-${mode.name}-${target.name}"
}

internal fun createPresets(db: SQLiteDatabase) {
    val columns="name TEXT NOT NULL,minutes INTEGER NOT NULL,mode TEXT NOT NULL,target TEXT NOT NULL"
    db.execSQL("CREATE TABLE presets(id INTEGER PRIMARY KEY AUTOINCREMENT,$columns)")
    db.execSQL("CREATE TABLE active_preset(id INTEGER PRIMARY KEY,$columns)")
    db.execSQL("""CREATE TABLE widget_presets(widgetId INTEGER NOT NULL,slot INTEGER NOT NULL,
        presetId INTEGER NOT NULL,PRIMARY KEY(widgetId,slot))""")
    db.execSQL("""INSERT INTO presets(name,minutes,mode,target) VALUES
        ('',25,'SINGLE','LOCAL'),('',45,'LOOP','FEISHU'),('',35,'LOOP','FEISHU'),('',90,'SINGLE','LOCAL')""")
}

private fun Cursor.presetAt(i: Int=0)=FocusPreset(getLong(i),getString(i+1),getInt(i+2),
    FocusMode.fromStored(getString(i+3)),DeliveryTarget.fromStored(getString(i+4)))

private fun FocusPreset.values()=ContentValues().apply {
    put("name",name.trim()); put("minutes",minutes); put("mode",mode.name); put("target",target.name)
}

internal fun Store.presets(): List<FocusPreset> = readableDatabase.rawQuery(
    "SELECT id,name,minutes,mode,target FROM presets ORDER BY id",null
).use { c -> buildList { while(c.moveToNext()) add(c.presetAt()) } }

internal fun Store.preset(id: Long): FocusPreset? = readableDatabase.rawQuery(
    "SELECT id,name,minutes,mode,target FROM presets WHERE id=?",arrayOf(id.toString())
).use { if(it.moveToFirst()) it.presetAt() else null }

internal fun Store.savePreset(plan: FocusPreset): Long = transaction {
    require(plan.minutes in 1..180 && plan.name.isNotBlank())
    if(plan.id==0L) writableDatabase.insertOrThrow("presets",null,plan.values())
    else {
        check(writableDatabase.update("presets",plan.values(),"id=?",arrayOf(plan.id.toString()))==1)
        plan.id
    }
}

internal fun Store.removePreset(id: Long)=transaction {
    writableDatabase.delete("widget_presets","presetId=?",arrayOf(id.toString()))
    writableDatabase.delete("presets","id=?",arrayOf(id.toString()))
}

/** This snapshot survives process death, edits, deletion and every automatic round. */
internal fun Store.activePreset(): FocusPreset? = readableDatabase.rawQuery(
    "SELECT id,name,minutes,mode,target FROM active_preset",null
).use { if(it.moveToFirst()) it.presetAt() else null }

internal fun Store.setActivePreset(preset: FocusPreset?) {
    writableDatabase.delete("active_preset",null,null)
    if(preset!=null) writableDatabase.insertOrThrow("active_preset",null,preset.values().apply { put("id",preset.id) })
}

/** Slot 0 is the Start button. The three quick-start buttons use slots 25, 35, 45. */
internal fun Store.bindWidget(widgetId: Int,slot: Int,presetId: Long?)=transaction {
    require(slot in listOf(0,25,35,45))
    val db=writableDatabase
    db.delete("widget_presets","widgetId=? AND slot=?",arrayOf(widgetId.toString(),slot.toString()))
    if(presetId!=null) {
        require(preset(presetId)!=null)
        db.execSQL("INSERT INTO widget_presets VALUES(?,?,?)",arrayOf(widgetId,slot,presetId))
    }
}
internal fun Store.forgetWidgets(ids: IntArray)=transaction {
    ids.forEach { writableDatabase.delete("widget_presets","widgetId=?",arrayOf(it.toString())) }
}
internal fun Store.widgetBindings(): Map<Int,Map<Int,FocusPreset>> {
    val map=mutableMapOf<Int,MutableMap<Int,FocusPreset>>()
    readableDatabase.rawQuery("""SELECT w.widgetId,w.slot,p.id,p.name,p.minutes,p.mode,p.target FROM widget_presets w
        JOIN presets p ON w.presetId=p.id""",null).use { c ->
        while(c.moveToNext()) map.getOrPut(c.getInt(0)) { mutableMapOf() }[c.getInt(1)]=c.presetAt(2)
    }
    return map
}
