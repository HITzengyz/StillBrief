package com.focusinbox.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.util.TypedValue
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal const val REVIEW_PAGE=15

internal fun MainActivity.openReview() {
    draft.reviewDate=LocalDate.now()
    show(REVIEW_PAGE)
}

internal fun MainActivity.reviewPage() {
    subpage(tr(R.string.review_title))
    val today=LocalDate.now()
    val date=draft.reviewDate.coerceIn(today.minusDays(29),today)
    val summary=Store(this).use { it.dailyReview(date) }
    val locale=resources.configuration.locales[0]
    val pick=row().apply { gravity=Gravity.CENTER }
    fun step(day: Long,enabled: Boolean) {
        val previous=day<0
        pick.addView(ImageButton(this).apply {
            id=if(previous) R.id.review_earlier else R.id.review_later
            contentDescription=tr(if(previous) R.string.review_previous else R.string.review_next)
            setImageDrawable(UiSymbols.drawable(context,"chevron",accent,21))
            if(previous) rotation=180f
            ripple(this); isEnabled=enabled; alpha=if(enabled) 1f else 0.28f
            setOnClickListener { draft.reviewDate=date.plusDays(day); show(REVIEW_PAGE) }
        },LinearLayout.LayoutParams(dp(48),dp(48)))
    }
    step(-1,date>today.minusDays(29))
    val day=when(date) {
        today -> tr(R.string.prefs_today)
        today.minusDays(1) -> tr(R.string.prefs_yesterday)
        else -> date.format(DateTimeFormatter.ofPattern("EEE",locale))
    }
    label(day,16f,true,pick).apply {
        gravity=Gravity.CENTER; layoutParams=LinearLayout.LayoutParams(0,-2,1f)
    }
    step(1,date<today)
    val panel=reviewCard(summary)
    val ledger=Store(this).use { db -> db.book(date.minusDays(6)).days+db.book(date).days }
    val d=ledger[date]
    val now=System.currentTimeMillis()
    val trend=estimateOverruns((0L..6L).mapNotNull { ledger[date.minusDays(it)] },now)
    if((d!=null && (d.slots.isNotEmpty() || d.logs.isNotEmpty())) || trend!=null || summary.focused>0 || summary.collected>0) {
        val comparison=card().apply { id=R.id.review_schedule }
        if(d!=null && (d.logs.isNotEmpty() || d.slots.isNotEmpty())) {
            val planned=(d.baseline ?: d.slots).sumOf { it.minutes }*60L
            label(tr(R.string.recap_time,plannerDuration(planned),plannerDuration(d.logs.sumOf { it.elapsed(now) })),
                15f,true,comparison)
        }
        summary.longest?.let {
            val time=DateTimeFormatter.ofPattern("HH:mm",locale).withZone(java.time.ZoneId.systemDefault())
            label(tr(R.string.recap_stretch,time.format(java.time.Instant.ofEpochMilli(it.start)),
                time.format(java.time.Instant.ofEpochMilli(it.end))),14f,parent=comparison)
        }
        if(summary.collected>0) label(tr(R.string.recap_kept,summary.collected,summary.selected),14f,parent=comparison)
        trend?.let { label(tr(R.string.recap_extra,it.title,it.days,plannerDuration(it.extraSeconds)),14f,parent=comparison) }
    }
    if(summary.focused==0L && summary.collected==0L && summary.delivered==0L && summary.rounds==0L) {
        label(tr(R.string.review_empty),14f).apply { gravity=Gravity.CENTER; setTextColor(palette.secondary); setPadding(0,dp(16),0,0) }
    } else button(tr(R.string.review_share),primary=true) { shareReview(panel) }.apply {
        id=R.id.review_share
        (layoutParams as LinearLayout.LayoutParams).topMargin=dp(16)
    }
}

/** All pixels in the shared bitmap come from these aggregates. No list, excerpt or contact is drawn. */
private fun MainActivity.reviewCard(summary: DailyReview): LinearLayout {
    val locale=resources.configuration.locales[0]
    val panel=card().apply {
        id=R.id.review_card
        setPadding(dp(20),dp(19),dp(20),dp(22))
        background=GradientDrawable(GradientDrawable.Orientation.TR_BL,
            intArrayOf(ColorUtils.blendARGB(palette.surface,accent,0.13f),palette.surface,palette.surface)).apply {
            cornerRadius=dp(24).toFloat()
        }
    }
    val heading=row(panel)
    label("StillBrief",15f,true,heading).apply {
        setCompoundDrawablesRelative(UiSymbols.drawable(context,"mark",accent,20),null,null,null)
        compoundDrawablePadding=dp(5); layoutParams=LinearLayout.LayoutParams(0,-2,1f)
    }
    label(summary.date.format(DateTimeFormatter.ofPattern("yyyy.MM.dd",locale)),14f,parent=heading).apply {
        setTextColor(palette.secondary); UiStyle.text(this,500,numbers=true)
    }
    label(tr(R.string.review_focused),14f,parent=panel).apply {
        setTextColor(palette.secondary); setPadding(0,dp(28),0,0)
    }
    val total=summary.focused/60000
    val duration=SpannableStringBuilder()
    fun part(n: Long,unit: Int) {
        duration.append(n.toString()).append(" ").append(tr(unit),RelativeSizeSpan(0.38f),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    if(total>=60) { part(total/60,R.string.review_hours); duration.append(" ") }
    if(summary.focused in 1L..59999L) duration.append("<")
    part(if(summary.focused in 1L..59999L) 1 else total%60,R.string.review_mins)
    label("",46f,parent=panel).apply {
        id=R.id.review_duration; text=duration; setPadding(0,0,0,0)
        maxLines=1; UiStyle.text(this,550,numbers=true)
        setAutoSizeTextTypeUniformWithConfiguration(22,46,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        layoutParams=LinearLayout.LayoutParams(-1,dp(67))
    }
    val chartHead=row(panel).apply { setPadding(0,dp(12),0,0) }
    label(tr(R.string.review_axis),14f,true,chartHead).layoutParams=LinearLayout.LayoutParams(0,-2,1f)
    val peak=summary.hours.maxOrNull() ?: 0
    val peakHours=summary.hours.indices.filter { summary.hours[it]==peak }
    if(peak>=60_000 && peakHours.size<=2) {
        val times=peakHours.joinToString(" / ") { clockText(it*60) }
        label(tr(R.string.review_high,times),13f,parent=chartHead).setTextColor(accent)
    }
    panel.addView(FocusHours(this).apply { bind(summary.hours) },LinearLayout.LayoutParams(-1,dp(124)))
    divider(panel,18)
    val stats=row(panel).apply { isBaselineAligned=false }
    fun metric(amount: Long,name: Int) {
        val column=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_HORIZONTAL }
        stats.addView(column,LinearLayout.LayoutParams(0,-2,1f))
        label(amount.toString(),25f,true,column).apply {
            gravity=Gravity.CENTER; UiStyle.text(this,550,numbers=true); setPadding(0,0,0,0)
        }
        label(tr(name),13f,parent=column).apply { gravity=Gravity.CENTER; setPadding(0,dp(5),0,0) }
    }
    metric(summary.rounds,R.string.review_intervals)
    metric(summary.collected,R.string.review_seen)
    metric(summary.delivered,R.string.review_alerts)
    return panel
}

private class FocusHours(c: Context): View(c) {
    private val palette=Palette(c)
    private val density=resources.displayMetrics.density
    private var hours=LongArray(24)
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private val axis=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=palette.secondary; textSize=TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,11f,resources.displayMetrics).coerceAtMost(15*density)
        textAlign=Paint.Align.CENTER
    }
    private val empty=palette.track
    private val base=palette.accent
    private val margin=7*density
    private var gradient: LinearGradient?=null
    fun bind(data: LongArray) {
        hours=data
        id=R.id.review_graph
        contentDescription=hours.indices.filter { hours[it]>0 }.joinToString(" · ") {
            context.getString(R.string.review_axis_description,it,(hours[it]/60000).coerceAtLeast(1))
        }
    }
    override fun onSizeChanged(w: Int,h: Int,oldw: Int,oldh: Int) {
        gradient=LinearGradient(0f,0f,0f,h*0.8f,Color.rgb(59,195,252),base,Shader.TileMode.CLAMP)
    }
    override fun onDraw(canvas: Canvas) {
        val step=(width-2*margin)/24f
        val radius=step*0.34f
        val baseline=height*0.76f
        val peak=hours.maxOrNull()
        for(i in hours.indices) {
            val x=margin+(i+0.5f)*step
            val value=(hours[i]/3600000f).coerceAtMost(1f)
            p.shader=if(value>0) gradient else null
            p.color=if(value>0) base else empty
            p.alpha=if(value>0 && hours[i]!=peak) 166 else 255
            val h=(value*(baseline-margin)).coerceAtLeast(2*radius)
            canvas.drawRoundRect(x-radius,baseline-h,x+radius,baseline,radius,radius,p)
        }
        for(i in 0..24 step 6) canvas.drawText(i.toString().padStart(2,'0'),margin+i*step,height-axis.descent(),axis)
    }
}

internal fun reviewIntent(c: Context,bitmap: Bitmap): Intent {
    val dir=File(c.cacheDir,"review-cards")
    if(!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create review directory")
    val cutoff=System.currentTimeMillis()-86400000
    dir.listFiles()?.filter { it.lastModified()<cutoff }?.forEach { it.delete() }
    val file=File.createTempFile("StillBrief-",".png",dir)
    file.outputStream().use { if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) throw IOException("PNG write failed") }
    val uri=FileProvider.getUriForFile(c,c.packageName+".review",file)
    return Intent(Intent.ACTION_SEND).apply {
        type="image/png"; putExtra(Intent.EXTRA_STREAM,uri)
        clipData=ClipData.newUri(c.contentResolver,"StillBrief",uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

private fun MainActivity.shareReview(card: View) {
    val button=findViewById<View>(R.id.review_share)
    button.isEnabled=false
    val bitmap=Bitmap.createBitmap(card.width,card.height,Bitmap.Config.ARGB_8888)
    card.draw(Canvas(bitmap))
    Thread {
        val intent=try { reviewIntent(applicationContext,bitmap) } catch(_: IOException) { null } finally { bitmap.recycle() }
        runOnUiThread {
            if(isFinishing || isDestroyed || !button.isAttachedToWindow) return@runOnUiThread
            button.isEnabled=true
            if(intent==null) toast(tr(R.string.review_problem))
            else try { startActivity(Intent.createChooser(intent,tr(R.string.review_share))) }
            catch(_: ActivityNotFoundException) { toast(tr(R.string.review_problem)) }
        }
    }.start()
}
