package com.focusinbox.app

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.animation.ValueAnimator
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

object UiMotion {
    val ease=PathInterpolator(0.215f,0.61f,0.355f,1f)
    val glide=PathInterpolator(0.22f,0.08f,0.18f,1f)
    val roll=PathInterpolator(0.32f,0.05f,0.18f,1f)

    fun press(view: View, scale: Float=0.978f) {
        fun size(value: Float, ms: Long) = ObjectAnimator.ofPropertyValuesHolder(view,
            PropertyValuesHolder.ofFloat(View.SCALE_X,value),
            PropertyValuesHolder.ofFloat(View.SCALE_Y,value)).apply {
            duration=ms
            interpolator=ease
        }
        view.stateListAnimator=StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed,android.R.attr.state_enabled),size(scale,85))
            addState(intArrayOf(),size(1f,170))
        }
    }

    fun revealActions(group: ViewGroup,animate: Boolean) {
        group.animate().cancel()
        group.alpha=1f
        if(animate && group.childCount>0 && group.visibility==View.VISIBLE && ValueAnimator.areAnimatorsEnabled()) {
            group.alpha=0f
            group.animate().alpha(1f).setDuration(220).setInterpolator(glide).start()
        }
    }

    fun changeLayout(parent: ViewGroup,fixed: ViewGroup?=null,change: ()->Unit) {
        TransitionManager.endTransitions(parent)
        if(parent.isLaidOut && ValueAnimator.areAnimatorsEnabled()) {
            TransitionManager.beginDelayedTransition(parent,TransitionSet().apply {
                if(fixed!=null) excludeChildren(fixed,true)
                addTransition(ChangeBounds().apply { duration=220; interpolator=glide })
                addTransition(Fade(Fade.OUT).apply { duration=85 })
                addTransition(Fade(Fade.IN).apply { duration=150; startDelay=50; interpolator=ease })
            })
        }
        change()
    }
    fun settle(parent: ViewGroup) { TransitionManager.endTransitions(parent) }
    fun confirm(view: View) {
        view.animate().cancel(); view.animate().withEndAction(null); view.alpha=1f; view.scaleX=1f; view.scaleY=1f
        if(!ValueAnimator.areAnimatorsEnabled()) return
        view.scaleX=0.88f; view.scaleY=0.88f
        // Unit-mass spring: stiffness 380, damping 18. A small scale change keeps the overshoot subtle.
        val omega=sqrt(380.0-9.0*9.0)
        view.animate().scaleX(1f).scaleY(1f).setDuration(400).setInterpolator { fraction ->
            if(fraction>=1f) 1f else {
                val t=fraction*0.4
                (1-exp(-9*t)*(cos(omega*t)+9/omega*sin(omega*t))).toFloat()
            }
        }.start()
    }
}
