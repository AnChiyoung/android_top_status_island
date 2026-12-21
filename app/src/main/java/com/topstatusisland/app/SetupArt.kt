package com.topstatusisland.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.max
import kotlin.math.min

/** 시작 설정 화면 위쪽의 움직이는 그림. 휴대전화 윗부분과 아일랜드를 그린다. */
class SetupArt(context: Context) : View(context) {

    enum class Kind { WELCOME, ACCESSIBILITY, LISTENER, STATUS_ICONS, POPUPS, DONE }

    var kind = Kind.WELCOME
        set(value) {
            field = value
            expand = 0f
            expanded = false
            invalidate()
        }

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    /** 한 바퀴 도는 시간(0..1) */
    private var t = 0f
    private val loop = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 3200
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    /** 처음 화면에서 눌러 펼치는 정도(0..1) */
    private var expand = 0f
    private var expanded = false
    private var expandAnim: ValueAnimator? = null

    init {
        isClickable = true
        contentDescription = "PillBar 미리보기"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        loop.start()
    }

    override fun onDetachedFromWindow() {
        loop.cancel()
        expandAnim?.cancel()
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility") // performClick 으로 넘긴다.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        // 어느 화면에서든 그림을 누르면 아일랜드가 펼쳐졌다 접힌다.
        expanded = !expanded
        expandAnim?.cancel()
        expandAnim = ValueAnimator.ofFloat(expand, if (expanded) 1f else 0f).apply {
            duration = 450
            interpolator = OvershootInterpolator(1.2f)
            addUpdateListener { expand = it.animatedValue as Float; invalidate() }
            start()
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        // 테두리까지 글자와 같은 폭에 맞춰 왼쪽 끝이 한 줄로 서게 한다.
        val phoneW = w - 12 * d
        val left = 6 * d
        val top = 16 * d
        val bottom = height.toFloat() + 40 * d // 아래는 잘라 휴대전화 윗부분만 보인다.
        val cx = w / 2
        val holeY = top + 24 * d

        // 휴대전화 몸체
        paint.style = Paint.Style.FILL
        paint.color = 0xFF1B1C20.toInt()
        rect.set(left - 6 * d, top - 6 * d, left + phoneW + 6 * d, bottom)
        canvas.drawRoundRect(rect, 46 * d, 46 * d, paint)
        paint.color = 0xFFFFFFFF.toInt()
        rect.set(left, top, left + phoneW, bottom)
        canvas.drawRoundRect(rect, 40 * d, 40 * d, paint)

        // 상태표시줄: 시계와 배터리
        paint.color = 0xFF1B1C20.toInt()
        paint.textSize = 13 * d
        paint.isFakeBoldText = true
        canvas.drawText("12:45", left + 26 * d, holeY + 5 * d, paint)
        paint.isFakeBoldText = false
        rect.set(left + phoneW - 50 * d, holeY - 5 * d, left + phoneW - 28 * d, holeY + 5 * d)
        canvas.drawRoundRect(rect, 3 * d, 3 * d, paint)

        if (kind == Kind.STATUS_ICONS) drawStatusIcons(canvas, left + 70 * d, holeY)

        // 화면 속 앱 아이콘 몇 개
        paint.color = 0xFFEDEFF4.toInt()
        val iconTop = holeY + 84 * d
        for (i in 0 until 4) {
            val x = left + 26 * d + i * (phoneW - 52 * d - 44 * d) / 3
            rect.set(x, iconTop, x + 44 * d, iconTop + 44 * d)
            canvas.drawRoundRect(rect, 14 * d, 14 * d, paint)
        }

        when (kind) {
            Kind.POPUPS -> drawPopup(canvas, left, phoneW, cx, holeY)
            Kind.ACCESSIBILITY -> drawPill(canvas, cx, holeY, appear = ease(t / 0.35f), open = expand)
            Kind.LISTENER -> drawPill(canvas, cx, holeY, 1f, max(expand, pulse(0.25f, 0.8f)), Content.MESSAGE)
            Kind.DONE -> drawPill(canvas, cx, holeY, 1f, max(expand, pulse(0.15f, 0.85f)), Content.CHECK)
            else -> drawPill(canvas, cx, holeY, 1f, max(expand, pulse(0.3f, 0.75f)), Content.MUSIC)
        }

        // 카메라 구멍
        paint.color = 0xFF000000.toInt()
        canvas.drawCircle(cx, holeY, 6 * d, paint)
        paint.color = 0xFF2A2D36.toInt()
        canvas.drawCircle(cx, holeY, 3 * d, paint)
    }

    private enum class Content { MUSIC, MESSAGE, CHECK }

    /** appear: 알약이 생기는 정도, open: 펼쳐지는 정도 */
    private fun drawPill(canvas: Canvas, cx: Float, cy: Float, appear: Float, open: Float, content: Content = Content.MUSIC) {
        if (appear <= 0f) return
        val o = open.coerceIn(0f, 1.15f)
        val pillW = lerp(14 * d, 124 * d, appear) + o * 120 * d
        val pillH = 30 * d + o * 62 * d
        val top = cy - 15 * d
        paint.color = 0xFF111214.toInt()
        rect.set(cx - pillW / 2, top, cx + pillW / 2, top + pillH)
        canvas.drawRoundRect(rect, lerp(15 * d, 28 * d, o.coerceAtMost(1f)), lerp(15 * d, 28 * d, o.coerceAtMost(1f)), paint)
        if (appear < 1f) return

        val accent = when (content) {
            Content.MUSIC -> 0xFFFF6B9D.toInt()
            Content.MESSAGE -> 0xFFFFD43B.toInt()
            Content.CHECK -> 0xFF34C759.toInt()
        }
        val closed = 1f - o.coerceAtMost(1f)
        // 접힌 모양: 왼쪽 점, 오른쪽 짧은 막대
        if (closed > 0f) {
            paint.alpha = (255 * closed).toInt()
            paint.color = accent; paint.alpha = (255 * closed).toInt()
            canvas.drawCircle(rect.left + 15 * d, cy, 7 * d, paint)
            paint.color = 0xFFFFFFFF.toInt(); paint.alpha = (200 * closed).toInt()
            rect.set(cx + 22 * d, cy - 2 * d, cx + 48 * d, cy + 2 * d)
            canvas.drawRoundRect(rect, 2 * d, 2 * d, paint)
            paint.alpha = 255
        }
        // 펼친 모양: 큰 아이콘과 글줄 두 개
        val shown = ((o - 0.5f) * 2).coerceIn(0f, 1f)
        if (shown > 0f) {
            val l = cx - pillW / 2 + 18 * d
            val iy = top + 22 * d
            paint.color = accent; paint.alpha = (255 * shown).toInt()
            if (content == Content.MUSIC) {
                rect.set(l, iy, l + 46 * d, iy + 46 * d)
                canvas.drawRoundRect(rect, 10 * d, 10 * d, paint)
            } else {
                canvas.drawCircle(l + 23 * d, iy + 23 * d, 23 * d, paint)
            }
            if (content == Content.CHECK) {
                paint.color = 0xFFFFFFFF.toInt(); paint.alpha = (255 * shown).toInt()
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 4 * d; paint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(l + 13 * d, iy + 24 * d, l + 20 * d, iy + 31 * d, paint)
                canvas.drawLine(l + 20 * d, iy + 31 * d, l + 33 * d, iy + 16 * d, paint)
                paint.style = Paint.Style.FILL
            }
            paint.color = 0xFFFFFFFF.toInt(); paint.alpha = (255 * shown).toInt()
            rect.set(l + 60 * d, iy + 8 * d, l + 60 * d + pillW * 0.45f, iy + 16 * d)
            canvas.drawRoundRect(rect, 4 * d, 4 * d, paint)
            paint.alpha = (130 * shown).toInt()
            rect.set(l + 60 * d, iy + 26 * d, l + 60 * d + pillW * 0.3f, iy + 33 * d)
            canvas.drawRoundRect(rect, 4 * d, 4 * d, paint)
            paint.alpha = 255
        }
    }

    /** 시계 옆 알림 아이콘이 하나씩 사라진다. */
    private fun drawStatusIcons(canvas: Canvas, x: Float, cy: Float) {
        val colors = intArrayOf(0xFFFFD43B.toInt(), 0xFF3D6BFF.toInt(), 0xFF34C759.toInt())
        for (i in colors.indices) {
            val gone = ease((t - 0.25f - i * 0.1f) / 0.15f) * (1f - ease((t - 0.85f) / 0.12f))
            paint.color = colors[i]
            paint.alpha = (255 * (1f - gone)).toInt()
            val s = (1f - gone * 0.5f) * 5 * d
            canvas.drawCircle(x + i * 15 * d, cy, s, paint)
        }
        paint.alpha = 255
    }

    /** 위에서 내려온 팝업이 아일랜드 안으로 빨려 들어간다. */
    private fun drawPopup(canvas: Canvas, left: Float, phoneW: Float, cx: Float, cy: Float) {
        val drop = ease(t / 0.2f)
        val into = ease((t - 0.45f) / 0.25f)
        drawPill(canvas, cx, cy, 1f, max(expand, pulse(0.6f, 0.9f)), Content.MESSAGE)
        if (into >= 1f) return
        val fullW = phoneW - 24 * d
        val bw = lerp(fullW, 40 * d, into)
        val bh = lerp(64 * d, 20 * d, into)
        val by = lerp(lerp(cy - 90 * d, cy + 24 * d, drop), cy - bh / 2, into)
        paint.color = 0xFFF1F2F6.toInt()
        paint.alpha = (255 * (1f - into)).toInt()
        rect.set(cx - bw / 2, by, cx + bw / 2, by + bh)
        canvas.save()
        canvas.clipRect(left, cy - 20 * d, left + phoneW, height.toFloat())
        canvas.drawRoundRect(rect, 20 * d, 20 * d, paint)
        paint.color = 0xFFFFD43B.toInt(); paint.alpha = (255 * (1f - into)).toInt()
        canvas.drawCircle(rect.left + 30 * d * (1 - into) + 10 * d, by + bh / 2, 14 * d * (1 - into * 0.6f), paint)
        paint.color = 0xFFC9CCD6.toInt(); paint.alpha = (255 * (1f - into)).toInt()
        rect.set(rect.left + 60 * d, by + bh * 0.3f, rect.left + 60 * d + bw * 0.5f, by + bh * 0.3f + 8 * d)
        if (into < 0.5f) canvas.drawRoundRect(rect, 4 * d, 4 * d, paint)
        canvas.restore()
        paint.alpha = 255
    }

    /** start~end 사이에서 0→1→0 으로 펼쳤다 접힌다. */
    private fun pulse(start: Float, end: Float): Float {
        if (t < start || t > end) return 0f
        val p = (t - start) / (end - start)
        return ease(min(p, 1f - p) * 5f)
    }

    private fun ease(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3 - 2 * c)
    }

    private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f
}
