package net.wzmn.wrappli.shell

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration

/**
 * A quick tap with two fingers ([ShellConfig.headerTap]: brings the hidden header bar over the page).
 *
 * The first finger goes to the page at once, as always. When a second one lands soon after, its
 * events (and the first finger's meanwhile) are held for a moment: if the fingers move, stay down
 * too long or a third one comes, everything held goes to the page in its order, so pinching and two-finger
 * gestures of maps work as before, only a moment late. If both lift quickly in place, it was the tap: the
 * page gets a cancel (the touch ended, no click), and [onTap] runs.
 */
class TwoFingerTap(
    private val slop: Int,
    private val deliver: (MotionEvent) -> Boolean,
    private val onTap: () -> Unit,
) {
    private enum class State { IDLE, ONE, HOLD, PASS }

    private var state = State.IDLE
    private val held = ArrayList<MotionEvent>()
    private val starts = HashMap<Int, Pair<Float, Float>>()
    private var secondAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val tooLong = Runnable { if (state == State.HOLD) release() }

    /** Each touch event of the window: true when it was taken care of here (held, or the tap). */
    fun onTouch(e: MotionEvent): Boolean {
        when (state) {
            State.IDLE, State.ONE, State.PASS -> {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        state = State.ONE
                        starts.clear(); note(e)
                    }
                    MotionEvent.ACTION_MOVE -> if (state == State.ONE && moved(e)) state = State.PASS
                    MotionEvent.ACTION_POINTER_DOWN -> if (state == State.ONE && e.pointerCount == 2 && e.eventTime - e.downTime < SECOND_WITHIN_MS) {
                        state = State.HOLD
                        secondAt = e.eventTime
                        note(e)
                        held.add(MotionEvent.obtain(e))
                        handler.postDelayed(tooLong, TAP_MS)
                        return true
                    } else state = State.PASS
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> state = State.IDLE
                }
                return false
            }
            State.HOLD -> {
                held.add(MotionEvent.obtain(e))
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> if (moved(e)) release()
                    MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> release()
                    MotionEvent.ACTION_UP -> if (e.eventTime - secondAt <= TAP_MS) tap() else release()
                }
                return true
            }
        }
    }

    private fun note(e: MotionEvent) {
        val i = e.actionIndex
        starts[e.getPointerId(i)] = e.getX(i) to e.getY(i)
    }

    private fun moved(e: MotionEvent): Boolean {
        for (i in 0 until e.pointerCount) {
            val s = starts[e.getPointerId(i)] ?: continue
            if (Math.hypot((e.getX(i) - s.first).toDouble(), (e.getY(i) - s.second).toDouble()) > slop) return true
        }
        return false
    }

    /** Not the tap: what was held goes to the page, in its order, and the rest of the touch after it. */
    private fun release() {
        handler.removeCallbacks(tooLong)
        val last = held.lastOrNull()?.actionMasked
        state = if (last == MotionEvent.ACTION_UP || last == MotionEvent.ACTION_CANCEL) State.IDLE else State.PASS
        val events = held.toList(); held.clear()
        events.forEach { deliver(it); it.recycle() }
    }

    /** The tap: the page has seen only the first finger go down, and now sees the touch cancelled. */
    private fun tap() {
        handler.removeCallbacks(tooLong)
        val last = held.last()
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(last.downTime, now, MotionEvent.ACTION_CANCEL, last.x, last.y, 0)
        held.forEach { it.recycle() }; held.clear()
        state = State.IDLE
        deliver(cancel); cancel.recycle()
        onTap()
    }

    /** The screen goes away: nothing stays held. */
    fun reset() {
        handler.removeCallbacks(tooLong)
        held.forEach { it.recycle() }; held.clear()
        state = State.IDLE
    }

    companion object {
        /** The second finger lands this soon after the first: two fingers put down together. */
        private const val SECOND_WITHIN_MS = 200L
        /** Both lift within this much after the second landed. */
        private const val TAP_MS = 250L

        fun slopOf(ctx: android.content.Context) = ViewConfiguration.get(ctx).scaledTouchSlop
    }
}
