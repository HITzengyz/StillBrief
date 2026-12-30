package com.focusinbox.app

import android.content.Intent
import android.net.Uri
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.DateTimeException
import kotlin.concurrent.thread

internal const val PLAN_IMPORT=810
internal const val PLAN_EXPORT=811
internal const val PLAN_CSV=812

internal fun MainActivity.plannerFiles() {
    val labels=listOf(R.string.task_import,R.string.task_export,R.string.task_csv)
    alert().setTitle(tr(R.string.task_backup)).setItems(labels.map { tr(it) }.toTypedArray()) { _,i ->
        val action=PLAN_IMPORT+i
        val csv=action==PLAN_CSV
        val intent=if(action==PLAN_IMPORT) Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            else Intent(Intent.ACTION_CREATE_DOCUMENT).setType(if(csv) "text/csv" else "application/json")
                .putExtra(Intent.EXTRA_TITLE,"Shixu-"+dayOf()+if(csv) ".csv" else ".json")
        try {
            startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE),action)
        } catch(_: android.content.ActivityNotFoundException) { toast(tr(R.string.task_file_error)) }
    }.setNegativeButton(tr(R.string.cancel),null).show()
}

internal fun MainActivity.plannerFile(action: Int,uri: Uri) {
    if(uri.scheme!="content") { toast(tr(R.string.task_file_error)); return }
    val app=applicationContext
    fun display(block: ()->Unit) = runOnUiThread { if(!isFinishing && !isDestroyed) block() }
    fun failed(id: Int)=display { toast(tr(id)) }
    thread(name="planner-backup") {
        try {
            val local=Store(app).use { it.book(null) }
            if(action!=PLAN_CSV && local.current!=null) {
                failed(R.string.task_import_stop); return@thread
            }
            if(action!=PLAN_IMPORT) {
                val data=if(action==PLAN_CSV) TimeBookJson.csv(local,System.currentTimeMillis()) else TimeBookJson.encode(local)
                val output=app.contentResolver.openOutputStream(uri,"wt") ?: throw IOException()
                output.bufferedWriter().use { it.write(data) }
                display { toast(tr(R.string.task_saved)) }
                return@thread
            }
            val input=app.contentResolver.openInputStream(uri) ?: throw IOException()
            val data=input.bufferedReader().use { reader ->
                val buf=CharArray(8192)
                buildString {
                    while(true) {
                        val n=reader.read(buf)
                        if(n<0) break
                        require(length+n<=16_000_000)
                        append(buf,0,n)
                    }
                }
            }
            val source=TimeBookJson.decode(JSONObject(data.removePrefix("\uFEFF")))
            if(source.current!=null) { failed(R.string.task_import_stop); return@thread }
            val merged=local.merge(source)
            val count=merged.days.size-local.days.size
            val goals=local.goalsRev==null && source.goalsRev!=null
            if(count==0 && !goals) { failed(R.string.task_no_new); return@thread }
            display {
                alert().setTitle(tr(R.string.task_import))
                    .setMessage(tr(if(goals) R.string.task_import_first else R.string.task_import_note,count))
                    .setNegativeButton(tr(R.string.cancel),null)
                    .setPositiveButton(tr(R.string.confirm)) { _,_ ->
                        thread(name="planner-merge") {
                            try {
                                Store(app).use { it.importPlanner(source) }
                                PlanSync.push(app)
                                TimerEngine.agendaChanged(app)
                                display { toast(tr(R.string.task_saved)); show(TODAY_PAGE) }
                            } catch(_: IllegalArgumentException) { failed(R.string.task_invalid) }
                            catch(_: android.database.sqlite.SQLiteException) { failed(R.string.task_file_error) }
                        }
                    }.show()
            }
        } catch(_: IOException) { failed(R.string.task_file_error) }
        catch(_: SecurityException) { failed(R.string.task_file_error) }
        catch(_: JSONException) { failed(R.string.task_invalid) }
        catch(_: DateTimeException) { failed(R.string.task_invalid) }
        catch(_: IllegalArgumentException) { failed(R.string.task_invalid) }
    }
}
