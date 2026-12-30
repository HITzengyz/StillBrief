package com.focusinbox.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** One optical size and stroke for navigation and small in-app actions. */
object UiSymbols {
    fun drawable(context: Context, name: String, color: Int, sizeDp: Int = 24): Drawable =
        Symbol(name, color, (sizeDp * context.resources.displayMetrics.density).toInt()).apply {
            setBounds(0, 0, intrinsicWidth, intrinsicHeight)
        }

    private class Symbol(val name: String, color: Int, val size: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; style = Paint.Style.STROKE; strokeWidth = 1.7f
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private fun Canvas.lines(vararg points: Float) {
            val path = Path().apply {
                moveTo(points[0], points[1]); for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
            }
            drawPath(path, paint)
        }
        override fun draw(canvas: Canvas) {
            canvas.save(); canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
            with(canvas) {
                when (name) {
                    "mark" -> {
                        paint.style = Paint.Style.FILL
                        val blue = paint.color
                        drawCircle(11f, 13f, 10f, paint)
                        paint.color = 0xffffffff.toInt()
                        drawRoundRect(7.2f, 8f, 9.8f, 18f, 1.3f, 1.3f, paint)
                        drawRoundRect(12.2f, 8f, 14.8f, 18f, 1.3f, 1.3f, paint)
                        paint.color = 0xff42d5ff.toInt()
                        drawCircle(20.5f, 3.5f, 3.2f, paint)
                        paint.color = blue
                        paint.style = Paint.Style.STROKE
                    }
                    "playTask", "pauseTask" -> {
                        drawCircle(12f,12f,9f,paint)
                        if(name=="playTask") {
                            paint.style=Paint.Style.FILL
                            lines(10f,7.8f,16.5f,12f,10f,16.2f,10f,7.8f)
                            paint.style=Paint.Style.STROKE
                        } else { lines(10f,9f,10f,15f); lines(14f,9f,14f,15f) }
                    }
                    "pairLink" -> {
                        save()
                        rotate(-45f,12f,12f)
                        drawRoundRect(1.5f,8f,11f,16f,4f,4f,paint)
                        drawRoundRect(13f,8f,22.5f,16f,4f,4f,paint)
                        lines(8f,12f,16f,12f)
                        restore()
                    }
                    "scan" -> {
                        lines(3f,8f,3f,4f,8f,4f); lines(16f,4f,21f,4f,21f,8f)
                        lines(3f,16f,3f,20f,8f,20f); lines(16f,20f,21f,20f,21f,16f)
                        lines(5f,12f,19f,12f)
                    }
                    "calendar" -> {
                        drawRoundRect(3f,5f,21f,21f,3f,3f,paint)
                        lines(8f,3f,8f,7f); lines(16f,3f,16f,7f); lines(3f,10f,21f,10f)
                        lines(8f,15f,10.5f,17.5f,16f,13f)
                    }
                    "focus" -> {
                        drawCircle(12f, 13.5f, 7.5f, paint); lines(9f, 2.5f, 15f, 2.5f)
                        lines(12f, 6f, 12f, 2.5f); lines(12f, 9.5f, 12f, 13.5f, 15f, 13.5f)
                    }
                    "notifications" -> {
                        drawPath(Path().apply {
                            moveTo(5f, 16.5f); lineTo(6.5f, 14f); lineTo(6.5f, 9f)
                            cubicTo(6.5f, 1.5f, 17.5f, 1.5f, 17.5f, 9f)
                            lineTo(17.5f, 14f); lineTo(19f, 16.5f); close()
                        }, paint)
                        drawArc(9.5f, 16.5f, 14.5f, 21.5f, 20f, 140f, false, paint)
                    }
                    "settings" -> {
                        lines(4f, 6f, 20f, 6f); lines(4f, 12f, 20f, 12f); lines(4f, 18f, 20f, 18f)
                        lines(9f, 3.5f, 9f, 8.5f); lines(15f, 9.5f, 15f, 14.5f); lines(9f, 15.5f, 9f, 20.5f)
                    }
                    "spark" -> {
                        drawPath(Path().apply {
                            moveTo(10f, 3.5f); quadTo(11f, 11f, 18f, 13f); quadTo(11f, 14f, 10f, 21.5f)
                            quadTo(9f, 14f, 2.5f, 13f); quadTo(9f, 11f, 10f, 3.5f); close()
                        },paint)
                        lines(18.5f, 2.5f, 18.5f, 8f); lines(16f, 5.2f, 21f, 5.2f)
                    }
                    "filter" -> lines(3f, 5f, 21f, 5f, 14f, 13f, 14f, 19f, 10f, 21f, 10f, 13f, 3f, 5f)
                    "shield" -> {
                        drawPath(Path().apply {
                            moveTo(12f, 2.5f); lineTo(20f, 6f); lineTo(20f, 11f)
                            quadTo(20f, 18f, 12f, 21.5f); quadTo(4f, 18f, 4f, 11f); lineTo(4f, 6f); close()
                        },paint)
                        lines(8.5f, 11.5f, 11f, 14f, 15.5f, 9.5f)
                    }
                    "lock" -> {
                        drawRoundRect(5f, 10f, 19f, 21f, 2.5f, 2.5f, paint)
                        drawArc(8f, 2.5f, 16f, 11.5f, 180f, 180f, false, paint)
                        lines(8f, 7f, 8f, 10f); lines(16f, 7f, 16f, 10f); lines(12f, 14.5f, 12f, 16.5f)
                    }
                    "phone" -> { drawRoundRect(5.5f, 2.5f, 18.5f, 21.5f, 3f, 3f, paint); lines(10.5f, 18f, 13.5f, 18f) }
                    "send" -> { lines(3f, 10f, 21f, 3f, 14f, 21f, 10f, 14f, 3f, 10f); lines(10f, 14f, 20f, 4f) }
                    "info" -> { drawCircle(12f,12f,9f,paint); lines(12f,11.5f,12f,16.5f); drawPoint(12f,7.5f,paint) }
                    "contrast" -> {
                        drawCircle(12f,12f,9f,paint)
                        paint.style=Paint.Style.FILL; drawArc(3f,3f,21f,21f,-90f,180f,true,paint); paint.style=Paint.Style.STROKE
                    }
                    "globe" -> {
                        drawCircle(12f,12f,9f,paint); drawOval(8f,3f,16f,21f,paint)
                        lines(3f,12f,21f,12f)
                    }
                    "dnd" -> { drawCircle(12f,12f,9f,paint); lines(8f,12f,16f,12f) }
                    "widgets" -> {
                        drawRoundRect(3f,3f,21f,10f,2f,2f,paint)
                        drawRoundRect(3f,14f,10f,21f,2f,2f,paint)
                        drawRoundRect(14f,14f,21f,21f,2f,2f,paint)
                    }
                    "bolt" -> lines(13f,2f,4f,14f,11f,14f,10f,22f,20f,9f,13f,9f,13f,2f)
                    "pulse" -> lines(2f,12f,7f,12f,10f,4f,14f,20f,17f,12f,22f,12f)
                    "plus" -> { lines(12f,5f,12f,19f); lines(5f,12f,19f,12f) }
                    "back" -> { lines(14f, 5f, 7f, 12f, 14f, 19f); lines(7f, 12f, 21f, 12f) }
                    "up" -> lines(6f, 15f, 12f, 9f, 18f, 15f)
                    "down" -> lines(6f, 9f, 12f, 15f, 18f, 9f)
                    "moon" -> drawPath(Path().apply {
                        moveTo(20.5f, 14.2f)
                        cubicTo(13.8f, 16.3f, 7.7f, 10.2f, 9.8f, 3.5f)
                        cubicTo(5.6f, 4.6f, 2.9f, 8.5f, 3.4f, 12.9f)
                        cubicTo(4.4f, 22.1f, 17.9f, 23.6f, 20.5f, 14.2f)
                        close()
                    }, paint)
                    "more" -> { paint.style=Paint.Style.FILL; for (y in listOf(5f,12f,19f)) drawCircle(12f,y,1.2f,paint); paint.style=Paint.Style.STROKE }
                    "chevron" -> lines(9f, 6f, 15f, 12f, 9f, 18f)
                    "arrow" -> { lines(5f, 12f, 19f, 12f); lines(13f, 6f, 19f, 12f, 13f, 18f) }
                    "edit" -> { lines(4f, 20f, 5f, 15f, 16f, 4f, 20f, 8f, 9f, 19f, 4f, 20f); lines(13.5f, 6.5f, 17.5f, 10.5f) }
                    "refresh" -> { drawArc(5f, 5f, 19f, 19f, 35f, 285f, false, paint); lines(14f, 3f, 18f, 7f, 13f, 8f) }
                    "check" -> lines(5f, 12f, 10f, 17f, 19f, 7f)
                    "close" -> { lines(6f, 6f, 18f, 18f); lines(6f, 18f, 18f, 6f) }
                }
            }
            canvas.restore()
        }
        override fun getIntrinsicWidth() = size
        override fun getIntrinsicHeight() = size
        override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
        @Suppress("DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
