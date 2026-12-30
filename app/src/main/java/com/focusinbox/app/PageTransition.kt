package com.focusinbox.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/** Owns only presentation; callers construct and commit the next page synchronously. */
class PageTransition(private val host: FrameLayout,private val animationsEnabled: ()->Boolean = { ValueAnimator.areAnimatorsEnabled() }) {
    enum class Direction { NONE, FORWARD, BACK }
    private var current: PageLayer?=null
    private var animation: ValueAnimator?=null
    private var generation=0
    val isAnimating: Boolean get()=animation!=null

    fun replace(content: View,animate: Boolean,direction: Direction=Direction.NONE) {
        finish()
        val previous=current
        val next=PageLayer(host.context).apply { addView(content,FrameLayout.LayoutParams(-1,-1)) }
        current=next
        previous?.blockOutgoing()
        host.addView(next,FrameLayout.LayoutParams(-1,-1))
        if(previous==null || !animate || host.width==0 || !animationsEnabled()) { finish(); return }

        val token=generation
        val distance=host.width.toFloat() * if(direction==Direction.BACK) -1f else 1f
        next.translationX=distance
        // A shared edge keeps adjacent pages opaque and aligned, even if the renderer drops a frame.
        animation=ValueAnimator.ofFloat(distance,0f).apply {
            duration=290
            interpolator=UiMotion.glide
            addUpdateListener {
                val edge=it.animatedValue as Float
                previous.translationX=edge-distance
                next.translationX=edge
            }
            addListener(object: AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { if(token==generation) finish() }
            })
            start()
        }
    }
    /** Cancel stale callbacks and settle only the latest page, including when paused mid-transition. */
    fun finish() {
        generation++
        val running=animation; animation=null
        running?.removeAllListeners(); running?.cancel()
        for(index in host.childCount-1 downTo 0) if(host.getChildAt(index)!==current) host.removeViewAt(index)
        current?.apply { alpha=1f; translationX=0f; translationY=0f; interactive=true }
    }
    fun clear() { finish(); host.removeAllViews(); current=null }

    private class PageLayer(context: Context): FrameLayout(context) {
        init { setBackgroundColor(context.getColor(R.color.sb_background)) }
        var interactive=true
            set(value) {
                field=value
                importantForAccessibility=if(value) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                descendantFocusability=if(value) FOCUS_AFTER_DESCENDANTS else FOCUS_BLOCK_DESCENDANTS
                if(!value) { clearFocus(); cancelPendingInputEvents() }
            }
        override fun dispatchTouchEvent(event: MotionEvent): Boolean = if(interactive) super.dispatchTouchEvent(event) else true
        fun blockOutgoing() {
            interactive=false
            fun disable(view: View) {
                view.isEnabled=false
                if(view is ViewGroup) for(index in 0 until view.childCount) disable(view.getChildAt(index))
            }
            disable(this)
        }
    }
}
