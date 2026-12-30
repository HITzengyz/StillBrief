package com.focusinbox.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews

class PlannerWidget: AppWidgetProvider() {
    override fun onUpdate(context: Context,manager: AppWidgetManager,ids: IntArray) {
        val pending=goAsync()
        FocusWidgets.execute {
            try { refresh(context,manager,force=true) } finally { pending.finish() }
        }
    }

    override fun onReceive(context: Context,intent: Intent) {
        if(intent.action!=ACTION) { super.onReceive(context,intent); return }
        val command=TaskAction.entries.find { it.name==intent.getStringExtra("cmd") } ?: return
        val project=intent.getStringExtra("project") ?: return
        val log=intent.getStringExtra("log")
        val pending=goAsync()
        val at=SystemClock.elapsedRealtime()
        FocusWidgets.execute {
            try {
                if(at-lastTap>=500) {
                    lastTap=at
                    TimerEngine.task(context,command,project,log)
                    refresh(context,AppWidgetManager.getInstance(context),force=true)
                }
            } finally { pending.finish() }
        }
    }
    companion object {
        private const val ACTION="com.focusinbox.app.TASK"
        private const val NOTICE=41
        private var lastTap=-1000L
        private val slots=listOf(R.id.task_slot0,R.id.task_slot1,R.id.task_slot2)
        private const val FLAGS=PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        private fun open(c: Context)=PendingIntent.getActivity(c,81,FocusWidgets.openIntent(c,TODAY_PAGE),FLAGS)
        internal fun command(c: Context,a: TaskAction,id: String,log: TaskLog?) =
            PendingIntent.getBroadcast(c,81,Intent(c,PlannerWidget::class.java).setAction(ACTION)
                .setData(Uri.parse("stillbrief://task/$id/$a/"+(log?.id ?: "idle")))
                .putExtra("cmd",a.name).putExtra("project",id).putExtra("log",log?.id),FLAGS)

        internal fun render(c: Context,b: TimeBook,now: Long): RemoteViews {
            val views=RemoteViews(c.packageName,R.layout.widget_planner)
            val log=b.current
            val p=log?.let { b.project(it.project) }
            fun button(index: Int,title: String?,action: TaskAction,id: String) {
                val slot=slots[index]
                views.setViewVisibility(slot,if(title==null) View.GONE else View.VISIBLE)
                if(title!=null) {
                    views.setTextViewText(slot,title)
                    views.setOnClickPendingIntent(slot,command(c,action,id,log))
                }
            }
            views.setViewVisibility(R.id.task_box,if(p==null) View.GONE else View.VISIBLE)
            if(log==null || p==null) {
                views.setChronometer(R.id.task_chrono,SystemClock.elapsedRealtime(),null,false)
                val projects=shortcuts(c,b)
                slots.indices.forEach { i ->
                    val project=projects.getOrNull(i)
                    button(i,project?.title(c),TaskAction.START,project?.id.orEmpty())
                }
            } else {
                val elapsed=b.day(dayOf(log.start)).spent(p.id,now)
                val running=log.running!=null
                views.setTextViewText(R.id.task_title,p.title(c))
                views.setOnClickPendingIntent(R.id.task_box,open(c))
                views.setChronometer(R.id.task_chrono,SystemClock.elapsedRealtime()-elapsed*1000,null,running)
                if(!running) views.setTextViewText(R.id.task_chrono,taskClock(elapsed))
                button(0,c.getString(if(running) R.string.task_pause else R.string.quick_resume),
                    if(running) TaskAction.PAUSE else TaskAction.RESUME,p.id)
                button(1,c.getString(R.string.task_finish),TaskAction.STOP,p.id)
                button(2,if(p.kind=="work") c.getString(R.string.task_reward) else null,TaskAction.DONE,p.id)
            }
            return views
        }

        internal fun shortcuts(c: Context,b: TimeBook):List<Project> {
            val choices=c.getSharedPreferences("settings",Context.MODE_PRIVATE).getString("taskSlots","").orEmpty().split(",")
            return (choices.mapNotNull { id -> b.visible.find { it.id==id } }+b.visible).distinctBy { it.id }.take(3)
        }

        // Only refresh the planner on ledger edits. Focus ticks and unrelated notifications
        // must not replace an interactive RemoteViews or repost a running chronometer.
        private var publishedRevision=-1L
        private var publishedLanguage: UiLanguage?=null
        internal fun refresh(context: Context,manager: AppWidgetManager,force: Boolean=false) {
            val revision=plannerRevision.get()
            val language=LocaleHelper.current(context)
            if(!force && revision==publishedRevision && language==publishedLanguage) return
            publishedRevision=revision
            publishedLanguage=language
            val c=LocaleHelper.wrap(context)
            AgendaWidget.publish(c)
            val ids=manager.getAppWidgetIds(ComponentName(context,PlannerWidget::class.java))
            val b=Store(c).use { db ->
                if(ids.isNotEmpty() || db.hasTask()) db.book() else null
            }
            if(b==null) { c.getSystemService(NotificationManager::class.java).cancel(NOTICE); return }
            val now=System.currentTimeMillis()
            if(ids.isNotEmpty()) manager.updateAppWidget(ids,render(c,b,now))
            val nm=c.getSystemService(NotificationManager::class.java)
            val l=b.current
            if(l==null) { nm.cancel(NOTICE); return }
            if(!nm.areNotificationsEnabled()) return
            val p=b.project(l.project) ?: return
            val channel="planner_timer"
            nm.createNotificationChannel(NotificationChannel(channel,c.getString(R.string.task_widget),NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false); setSound(null,null)
            })
            val running=l.running!=null
            val used=b.day(dayOf(l.start)).spent(p.id,now)
            val n=Notification.Builder(c,channel).setContentTitle(p.title(c))
                .setContentText(if(running) c.getString(R.string.task_spent) else c.getString(R.string.task_paused)+" · "+taskClock(used))
                .setSmallIcon(R.drawable.ic_notification).setOngoing(true).setOnlyAlertOnce(true)
                .setWhen(now-used*1000).setUsesChronometer(running).setShowWhen(running).setContentIntent(open(c))
            fun action(title: Int,a: TaskAction) {
                n.addAction(Notification.Action.Builder(null,c.getString(title),command(c,a,p.id,l)).build())
            }
            if(running) action(R.string.task_pause,TaskAction.PAUSE) else action(R.string.quick_resume,TaskAction.RESUME)
            action(R.string.task_finish,TaskAction.STOP)
            if(p.kind=="work") action(R.string.task_reward,TaskAction.DONE)
            nm.notify(NOTICE,n.build())
        }
    }
}
