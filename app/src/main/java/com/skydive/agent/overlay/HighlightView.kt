package com.skydive.agent.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.View

/**
 * Full-screen, touch-transparent overlay view used to briefly mark
 * where Skydive is about to tap or swipe.
 */
class HighlightView(context: Context) : View(context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF2563EB")
        style = Paint.Style.STROKE
        strokeWidth = 8f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#442563EB")
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF06B6D4")
        style = Paint.Style.STROKE
        strokeWidth = 10f
        strokeCap = Paint.Cap.ROUND
    }

    private var tapPoint: Pair<Float, Float>? = null
    private var swipeSegment: FloatArray? = null
    private val clearTask = Runnable {
        tapPoint = null
        swipeSegment = null
        invalidate()
    }

    fun showTap(x: Float, y: Float, durationMs: Long = 650L) {
        mainHandler.removeCallbacks(clearTask)
        swipeSegment = null
        tapPoint = x to y
        invalidate()
        mainHandler.postDelayed(clearTask, durationMs)
    }

    fun showSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 650L) {
        mainHandler.removeCallbacks(clearTask)
        tapPoint = null
        swipeSegment = floatArrayOf(x1, y1, x2, y2)
        invalidate()
        mainHandler.postDelayed(clearTask, durationMs)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        tapPoint?.let { (x, y) ->
            canvas.drawCircle(x, y, 42f, fillPaint)
            canvas.drawCircle(x, y, 42f, ringPaint)
        }
        swipeSegment?.let { pts ->
            canvas.drawLine(pts[0], pts[1], pts[2], pts[3], linePaint)
            canvas.drawCircle(pts[0], pts[1], 18f, fillPaint)
            canvas.drawCircle(pts[2], pts[3], 24f, ringPaint)
        }
    }
}
