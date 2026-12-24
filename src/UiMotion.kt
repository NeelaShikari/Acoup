package acoup

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator

/** Short, system-aware feedback for controls and expanding panels. */
object UiMotion {
    private val easing = DecelerateInterpolator()

    fun decorate(view: View, radius: Float) {
        val mask = GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.WHITE)
        }
        val pressed = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed),GradientDrawable().apply {
                cornerRadius = radius
                setColor(0x20ffffff)
            })
            addState(intArrayOf(),ColorDrawable(Color.TRANSPARENT))
        }
        view.foreground = RippleDrawable(ColorStateList.valueOf(0x33ffffff),pressed,mask)
        view.setOnTouchListener { target, event ->
            if (target.isEnabled) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> scale(target,.975f,45)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> scale(target,1f,90)
                }
            }
            false
        }
    }

    private fun scale(view: View, value: Float, duration: Long) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.animate().cancel()
            view.scaleX = 1f
            view.scaleY = 1f
            return
        }
        view.animate().scaleX(value).scaleY(value).setDuration(duration)
            .setInterpolator(easing).start()
    }

    fun expand(parent: ViewGroup) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val transition = TransitionSet().setOrdering(TransitionSet.ORDERING_TOGETHER)
            .addTransition(ChangeBounds()).addTransition(Fade()).setDuration(120)
        TransitionManager.beginDelayedTransition(parent,transition)
    }
}
