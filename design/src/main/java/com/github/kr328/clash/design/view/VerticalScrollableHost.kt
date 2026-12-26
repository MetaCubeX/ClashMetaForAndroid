package com.github.kr328.clash.design.view

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.absoluteValue

class VerticalScrollableHost @JvmOverloads constructor(
    context: Context,
    attributeSet: AttributeSet? = null,
    defStyleAttr: Int = 0,
    defStyleRes: Int = 0
) : FrameLayout(context, attributeSet, defStyleAttr, defStyleRes) {
    private var initialX = 0f
    private var initialY = 0f
    private var decisionMade = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        val parentView = parent ?: return super.onInterceptTouchEvent(ev)

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                initialX = ev.x
                initialY = ev.y
                decisionMade = false
                parentView.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!decisionMade) {
                    val dx = (ev.x - initialX).absoluteValue
                    val dy = (ev.y - initialY).absoluteValue
                    if (dx > touchSlop || dy > touchSlop) {
                        decisionMade = true
                        // Release to ViewPager2 when the gesture is clearly horizontal.
                        if (dx > dy * 1.15f) {
                            parentView.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                decisionMade = false
            }
        }

        return super.onInterceptTouchEvent(ev)
    }
}