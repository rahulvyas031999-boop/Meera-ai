package com.meraai.app

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager

class MeeraOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var edgeView: EdgeLightingView? = null

    companion object {
        @Volatile var isRunning = false
            private set
        @Volatile var temporarilyHidden = false

        fun start(ctx: Context) {
            if (isRunning) return
            if (!Cfg.overlayEnabled || !Prefs(ctx).overlayEnabled) return
            if (!Settings.canDrawOverlays(ctx)) return
            try {
                ctx.startService(Intent(ctx, MeeraOverlayService::class.java))
            } catch (_: Exception) {}
        }

        fun stop(ctx: Context) {
            if (!isRunning) return
            try {
                ctx.stopService(Intent(ctx, MeeraOverlayService::class.java))
            } catch (_: Exception) {}
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        isRunning = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        edgeView = EdgeLightingView(this)
        try {
            windowManager?.addView(edgeView, params)
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        isRunning = false
        try {
            edgeView?.let { windowManager?.removeView(it) }
            edgeView = null
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

class EdgeLightingView(context: Context) : View(context) {
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 14f
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 28f
        alpha = 90
    }
    private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E60B1221")
        style = Paint.Style.FILL
    }
    private val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8838BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#334155")
        style = Paint.Style.FILL
    }
    private val fillBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2EE6A8")
        style = Paint.Style.FILL
    }
    private val headerTxtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        textSize = 30f
        isFakeBoldText = true
    }
    private val countTxtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2EE6A8")
        textSize = 27f
        textAlign = Paint.Align.RIGHT
        isFakeBoldText = true
    }
    private val stepDonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2EE6A8")
        textSize = 26f
        isFakeBoldText = true
    }
    private val stepRunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        textSize = 27f
        isFakeBoldText = true
    }
    private val stepPendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 25f
    }
    private val stepFailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F87171")
        textSize = 26f
        isFakeBoldText = true
    }
    private val rect = RectF()
    private val cardRect = RectF()
    private val barRect = RectF()
    private var hue = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (MeeraOverlayService.temporarilyHidden) {
            postInvalidateOnAnimation()
            return
        }

        hue = (hue + 3.5f) % 360f
        val c1 = Color.HSVToColor(floatArrayOf(hue, 0.95f, 1f))
        val c2 = Color.HSVToColor(floatArrayOf((hue + 90f) % 360f, 0.95f, 1f))
        val c3 = Color.HSVToColor(floatArrayOf((hue + 180f) % 360f, 0.95f, 1f))
        val c4 = Color.HSVToColor(floatArrayOf((hue + 270f) % 360f, 0.95f, 1f))

        val shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            intArrayOf(c1, c2, c3, c4, c1),
            null, Shader.TileMode.CLAMP
        )
        strokePaint.shader = shader
        glowPaint.shader = shader

        val pad = 8f
        rect.set(pad, pad, width.toFloat() - pad, height.toFloat() - pad)
        canvas.drawRoundRect(rect, 38f, 38f, glowPaint)
        canvas.drawRoundRect(rect, 38f, 38f, strokePaint)

        val chainSnap = MeeraCommandChain.getOverlaySnapshot()
        if (chainSnap != null && chainSnap.steps.isNotEmpty()) {
            val steps = chainSnap.steps
            val visibleCount = minOf(steps.size, 6)
            val cardW = (width * 0.88f).coerceAtMost(900f)
            val rowH = 42f
            val cardH = 104f + visibleCount * rowH
            val left = (width - cardW) / 2f
            val bottomMargin = (height * 0.085f).coerceAtLeast(110f)
            val top = (height - bottomMargin - cardH).coerceAtLeast(110f)

            cardRect.set(left, top, left + cardW, top + cardH)
            canvas.drawRoundRect(cardRect, 28f, 28f, cardBgPaint)
            canvas.drawRoundRect(cardRect, 28f, 28f, cardBorderPaint)

            val doneCnt = steps.count { it.status == "DONE" }
            val titleText = if (chainSnap.active) "⚡ ${chainSnap.title}" else "✅ ${chainSnap.title}"
            canvas.drawText(titleText.take(28), left + 26f, top + 46f, headerTxtPaint)
            canvas.drawText("$doneCnt/${steps.size}", left + cardW - 26f, top + 46f, countTxtPaint)

            val barL = left + 26f
            val barR = left + cardW - 26f
            val barT = top + 62f
            barRect.set(barL, barT, barR, barT + 9f)
            canvas.drawRoundRect(barRect, 5f, 5f, trackPaint)
            val frac = (doneCnt.toFloat() / steps.size.coerceAtLeast(1).toFloat()).coerceIn(0.06f, 1f)
            barRect.set(barL, barT, barL + (barR - barL) * frac, barT + 9f)
            canvas.drawRoundRect(barRect, 5f, 5f, fillBarPaint)

            var yPos = top + 106f
            val startIdx = if (steps.size <= visibleCount) 0 else {
                val runIdx = steps.indexOfFirst { it.status == "RUNNING" }.takeIf { it >= 0 } ?: (steps.size - 1)
                (runIdx - 2).coerceIn(0, steps.size - visibleCount)
            }
            for (i in startIdx until minOf(startIdx + visibleCount, steps.size)) {
                val st = steps[i]
                val (icon, paint) = when (st.status) {
                    "DONE" -> "✓" to stepDonePaint
                    "RUNNING" -> "●" to stepRunPaint
                    "FAILED" -> "✕" to stepFailPaint
                    else -> "○" to stepPendPaint
                }
                val cleanLbl = if (st.label.length > 34) st.label.take(33) + "…" else st.label
                canvas.drawText("$icon  ${i + 1}. $cleanLbl", left + 28f, yPos, paint)
                yPos += rowH
            }
        } else {
            val badge = MeeraMission.overlayBadge()
            if (badge.isNotEmpty()) {
                val pillW = (width * 0.72f).coerceAtMost(720f)
                val pillH = 76f
                val left = (width - pillW) / 2f
                val top = 96f
                val pillRect = RectF(left, top, left + pillW, top + pillH)
                val bgP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#DD090D18")
                    style = Paint.Style.FILL
                }
                val brdP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#2EE6A8")
                    style = Paint.Style.STROKE
                    strokeWidth = 3f
                }
                val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 31f
                    textAlign = Paint.Align.CENTER
                    isFakeBoldText = true
                }
                canvas.drawRoundRect(pillRect, 38f, 38f, bgP)
                canvas.drawRoundRect(pillRect, 38f, 38f, brdP)
                val shortBadge = if (badge.length > 36) badge.take(35) + "…" else badge
                canvas.drawText(shortBadge, width / 2f, top + 49f, txtP)
            }
        }

        postInvalidateOnAnimation()
    }
}
