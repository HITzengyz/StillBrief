package com.focusinbox.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.*
import android.net.Uri
import android.os.PowerManager
import android.view.View
import android.widget.RemoteViews

internal fun Slot.display(c:Context,b:TimeBook)=title.ifEmpty { b.project(project)?.title(c) ?: project }
internal fun DatedSlot.key()=Uri.Builder().scheme("stillbrief").authority("agenda")
    .appendPath(slot.id).appendPath(start.toString()).appendPath(end.toString()).appendPath(slot.project).build()

class AgendaWidget:AppWidgetProvider() {
    override fun onReceive(context:Context,intent:Intent) {
        if(intent.action!=START) { super.onReceive(context,intent); return }
        val pending=goAsync()
        FocusWidgets.execute {
            try {
                val current=Store(context).use { it.agenda(System.currentTimeMillis()).current }
                if(current!=null && current.key()==intent.data)
                    TimerEngine.task(context,TaskAction.START,current.slot.project,null,current.slot.title,current)
                publish(LocaleHelper.wrap(context))
            } finally { pending.finish() }
        }
    }
    override fun onUpdate(c:Context,m:AppWidgetManager,ids:IntArray)=update(c)
    override fun onDisabled(c:Context)=update(c)
    private fun update(c:Context) {
        val pending=goAsync()
        FocusWidgets.execute { try { publish(LocaleHelper.wrap(c)) } finally { pending.finish() } }
    }
    companion object {
        private const val START="com.focusinbox.app.AGENDA_START"
        private const val FLAGS=PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        private var listening=false
        private val ticks=object:BroadcastReceiver() {
            override fun onReceive(c:Context,i:Intent) {
                if(c.getSystemService(PowerManager::class.java).isInteractive)
                    FocusWidgets.execute { publish(LocaleHelper.wrap(c)) }
            }
        }

        @Synchronized internal fun publish(c:Context) {
            val manager=AppWidgetManager.getInstance(c)
            val ids=manager.getAppWidgetIds(ComponentName(c,AgendaWidget::class.java))
            val app=c.applicationContext
            if(ids.isEmpty()) {
                if(listening) { app.unregisterReceiver(ticks); listening=false }
                return
            }
            val now=System.currentTimeMillis()
            Store(c).use { db ->
                val b=db.book(dayOf(now))
                val agenda=db.agenda(now,b)
                manager.updateAppWidget(ids,render(c,b,agenda,now))
                if(agenda.current!=null && !listening) {
                    app.registerReceiver(ticks,IntentFilter(Intent.ACTION_TIME_TICK).apply {
                        addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
                    })
                    listening=true
                } else if(agenda.current==null && listening) {
                    app.unregisterReceiver(ticks); listening=false
                }
            }
        }

        internal fun render(c:Context,b:TimeBook,agenda:Agenda,now:Long):RemoteViews {
            val views=RemoteViews(c.packageName,R.layout.widget_agenda)
            val open=PendingIntent.getActivity(c,95,FocusWidgets.openIntent(c,TODAY_PAGE),FLAGS)
            val active=b.current
            val live=active?.let { b.project(it.project) }
            val event=agenda.current
            val following=agenda.next
            fun text(id:Int,s:String)=views.setTextViewText(id,s)
            fun start(id:Int,cmd:PendingIntent) {
                text(R.id.agenda_start,c.getString(id))
                views.setOnClickPendingIntent(R.id.agenda_start,cmd)
            }
            views.setOnClickPendingIntent(R.id.agenda_widget,open)
            views.setViewVisibility(R.id.agenda_finish,if(live!=null) View.VISIBLE else View.GONE)
            val next=if(event!=null && live!=null && event.slot.project!=live.id) event else following
            text(R.id.agenda_next,if(next!=null && (active!=null || event!=null))
                (if(next.date==dayOf(now)) c.getString(R.string.ag_next) else next.date.toString().takeLast(5))+
                " "+slotTime(next.slot.from)+" "+next.slot.display(c,b)
                else if(event==null && active==null) "" else c.getString(R.string.ag_no_next))
            val aligned=event?.takeIf { live==null || live.id==it.slot.project }
            val remaining=aligned?.let { c.getString(R.string.ag_left,((it.end-now+59999)/60000).coerceAtLeast(0).toInt()) }
            if(active!=null && live!=null) {
                val paused=active.running==null
                text(R.id.agenda_status,c.getString(if(paused) R.string.task_paused else R.string.task_counting))
                text(R.id.agenda_title,active.label.ifEmpty { live.title(c) })
                text(R.id.agenda_window,if(aligned!=null) aligned.slot.range()+" · "+remaining else planTime(active.start)+" – …")
                start(if(paused) R.string.quick_resume else R.string.task_pause,
                    PlannerWidget.command(c,if(paused) TaskAction.RESUME else TaskAction.PAUSE,live.id,active))
                views.setOnClickPendingIntent(R.id.agenda_finish,PlannerWidget.command(c,TaskAction.STOP,live.id,active))
            } else if(event!=null) {
                text(R.id.agenda_status,c.getString(R.string.ag_now)+" · "+remaining)
                text(R.id.agenda_title,event.slot.display(c,b))
                text(R.id.agenda_window,event.slot.range())
                start(R.string.task_start,PendingIntent.getBroadcast(c,95,Intent(c,AgendaWidget::class.java)
                    .setAction(START).setData(event.key()),FLAGS))
            } else {
                text(R.id.agenda_status,c.getString(if(following==null) R.string.nav_today else R.string.ag_future))
                text(R.id.agenda_title,following?.slot?.display(c,b) ?: c.getString(R.string.ag_empty))
                text(R.id.agenda_window,following?.let { (if(it.date!=dayOf(now)) it.date.toString().takeLast(5)+"  " else "")+it.slot.range() }.orEmpty())
                start(R.string.ag_plan,open)
            }
            return views
        }
    }
}
