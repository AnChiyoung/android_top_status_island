package com.topstatusisland.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

enum class IslandMode { IDLE, COMPACT, EXPANDED }

/** 알약 모양과 변형 애니메이션, 터치를 담당한다. 무엇을 보여줄지는 서비스가 정한다. */
@SuppressLint("ViewConstructor")
class IslandView(context: Context, private val host: Host) : FrameLayout(context) {

    interface Host {
        fun resizeWindow(width: Int, height: Int)
        fun onSettled()
        fun onTap()
        fun onLongPress()
        fun onSwipeUp()
        fun onSwipeDown()
        /** 왼쪽으로 쓸면 1(다음), 오른쪽으로 쓸면 -1(이전) */
        fun onSwipeSide(direction: Int)
        fun onOutsideTouch()
        fun onAction(action: AlertAction)
    }

    private val pill = FrameLayout(context)
    private var body: View? = null
    private var animator: ValueAnimator? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    /** 쓸기나 길게 누르기로 이미 처리한 터치인지 */
    private var handled = false
    private val longPress = Runnable {
        handled = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        host.onLongPress()
    }

    private var pillHeight = 0
    private var holeSize = 0
    private var screenWidth = 0
    private var extraWidth = 0
    private var targetWidth = 0
    private var targetHeight = 0
    private var shown: Pair<IslandContent?, IslandMode>? = null

    /** 0이 아니면 다음 내용 교체를 그 방향으로 미끄러뜨린다. */
    var slideDirection = 0

    val isAnimating get() = animator != null

    init {
        pill.setBackgroundColor(Color.BLACK)
        pill.clipToOutline = true
        pill.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val radius = minOf(view.height / 2f, dp(32).toFloat())
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        addView(pill, LayoutParams(0, 0, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    }

    fun setGeometry(pillHeight: Int, holeSize: Int, screenWidth: Int, extraWidth: Int) {
        this.pillHeight = pillHeight
        this.holeSize = holeSize
        this.screenWidth = screenWidth
        this.extraWidth = extraWidth
        shown = null
    }

    fun render(content: IslandContent?, mode: IslandMode) {
        val next = content to mode
        if (next == shown) return
        val sameShape = shown?.first?.key == content?.key && shown?.second == mode
        shown = next

        val (width, height) = sizeOf(content, mode)
        val view = when (mode) {
            IslandMode.IDLE -> null
            IslandMode.COMPACT -> compactBody(content)
            IslandMode.EXPANDED -> expandedBody(content)
        }
        swapBody(view, width, height, fade = !sameShape)
        contentDescription = describe(content)
        animateTo(width, height)
    }

    private fun sizeOf(content: IslandContent?, mode: IslandMode): Pair<Int, Int> = when (mode) {
        IslandMode.IDLE -> pillHeight to pillHeight
        IslandMode.COMPACT -> {
            val side = if (content is IslandContent.Charging) dp(84) else pillHeight + dp(28)
            (holeSize + side * 2 + extraWidth) to pillHeight
        }
        IslandMode.EXPANDED -> {
            val width = minOf(screenWidth - dp(24), dp(400))
            val inner = when (content) {
                is IslandContent.Music -> dp(136)
                is IslandContent.Alert -> if (content.actions.isEmpty()) dp(64) else dp(112)
                is IslandContent.Live -> dp(64) +
                    (if (content.progress != null) dp(14) else 0) +
                    (if (content.actions.isNotEmpty()) dp(48) else 0)
                else -> dp(48)
            }
            width to pillHeight + inner
        }
    }

    // ── 애니메이션 ────────────────────────────────────────

    private fun swapBody(view: View?, width: Int, height: Int, fade: Boolean) {
        val slide = slideDirection * dp(60).toFloat()
        val old = body
        body = view
        if (old != null) {
            old.animate().cancel()
            if (fade) {
                old.animate().alpha(0f).translationX(-slide).setStartDelay(0)
                    .setDuration(if (slide == 0f) 90 else 160)
                    .withEndAction { pill.removeView(old) }
            } else {
                pill.removeView(old)
            }
        }
        if (view != null) {
            // 내용은 처음부터 최종 크기로 배치하고 알약만 늘려, 글자가 흔들리지 않게 한다.
            pill.addView(view, LayoutParams(width, height, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            if (fade) {
                view.alpha = 0f
                view.translationX = slide
                view.animate().alpha(1f).translationX(0f).setStartDelay(90).setDuration(180)
            }
        }
    }

    private fun animateTo(width: Int, height: Int) {
        if (width == targetWidth && height == targetHeight) {
            // 위치만 바뀐 경우. 애니메이션 중이면 끝날 때 창이 맞춰진다.
            if (animator == null) host.resizeWindow(width, height)
            return
        }
        targetWidth = width
        targetHeight = height
        animator?.let { it.removeAllListeners(); it.cancel() }

        val lp = pill.layoutParams
        val fromW = if (lp.width > 0) lp.width else pillHeight
        val fromH = if (lp.height > 0) lp.height else pillHeight
        // 매 프레임 바꾸면 끊기므로 먼저 넉넉히 키우고, 끝난 뒤 딱 맞게 줄인다.
        // 줄여야 알약 바깥의 터치가 아래 화면으로 전달된다.
        host.resizeWindow(maxOf(fromW, width) + dp(24), maxOf(fromH, height) + dp(24))

        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480
            setInterpolator(::spring)
            addUpdateListener {
                val t = it.animatedValue as Float
                resizePill(
                    (fromW + (width - fromW) * t).toInt().coerceAtLeast(1),
                    (fromH + (height - fromH) * t).toInt().coerceAtLeast(1),
                )
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    resizePill(width, height)
                    host.resizeWindow(width, height)
                    host.onSettled()
                }
            })
            start()
        }
    }

    /** 홈으로 돌아왔을 때 카메라 자리에서 커지며 나타난다. */
    fun popIn() {
        pill.animate().cancel()
        pill.scaleX = 0.3f
        pill.scaleY = 0.6f
        pill.alpha = 0f
        pill.animate().scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(420).setInterpolator(::spring)
    }

    /** 넘길 내용이 없을 때 쓸던 방향으로 살짝 밀렸다가 돌아온다. */
    fun nudge(direction: Int) {
        pill.animate().cancel()
        pill.scaleX = 1f
        pill.scaleY = 1f
        pill.alpha = 1f
        pill.translationX = -direction * dp(10).toFloat()
        pill.animate().translationX(0f).setDuration(420).setInterpolator(::spring)
    }

    private fun resizePill(width: Int, height: Int) {
        pill.layoutParams = pill.layoutParams.also { it.width = width; it.height = height }
        pill.invalidateOutline()
    }

    /** 살짝 넘쳤다가 돌아오는 감쇠 스프링. damping을 키우면 덜 출렁인다. */
    private fun spring(t: Float): Float {
        if (t >= 1f) return 1f
        val damping = 8f
        val frequency = 9f
        return 1f - exp(-damping * t) * (cos(frequency * t) + damping / frequency * sin(frequency * t))
    }

    // ── 터치 ──────────────────────────────────────────────

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = e.rawX
            downY = e.rawY
            handled = false
        }
        // 버튼 위에서 시작했더라도 쓸면 제스처로 처리한다.
        return e.actionMasked == MotionEvent.ACTION_MOVE &&
            (abs(e.rawY - downY) > slop || abs(e.rawX - downX) > slop)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> host.onOutsideTouch()
            MotionEvent.ACTION_DOWN -> postDelayed(longPress, LONG_PRESS_MS)
            // 손을 뗄 때까지 기다리면 시스템이 상단 쓸기를 가로채 취소하므로 움직이는 즉시 반응한다.
            MotionEvent.ACTION_MOVE -> {
                val dy = e.rawY - downY
                val dx = e.rawX - downX
                if (abs(dy) > slop || abs(dx) > slop) removeCallbacks(longPress)
                if (!handled && abs(dy) > slop && abs(dy) >= abs(dx)) {
                    handled = true
                    if (dy < 0) host.onSwipeUp() else host.onSwipeDown()
                } else if (!handled && abs(dx) > slop * 2 && abs(dx) > abs(dy)) {
                    handled = true
                    host.onSwipeSide(if (dx < 0) 1 else -1)
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (!handled && abs(e.rawX - downX) <= slop) performClick()
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        host.onTap()
        return true
    }

    // ── 내용 ──────────────────────────────────────────────

    private fun describe(content: IslandContent?): String = when (content) {
        is IslandContent.Music -> "재생 중: ${content.title}, ${content.artist}"
        is IslandContent.Alert -> "${content.title}, ${content.text}"
        is IslandContent.Live -> "${content.title}, ${content.text}"
        is IslandContent.Charging -> "충전 중, ${content.level}퍼센트"
        null -> "PillBar"
    }

    private fun compactBody(content: IslandContent?): View = row().apply {
        setPadding(dp(6), 0, dp(10), 0)
        val iconSize = pillHeight - dp(10)
        when (content) {
            is IslandContent.Music -> {
                addView(art(content.art, iconSize, iconSize / 2))
                addView(spacer())
                addView(
                    Waveform(context, accentOf(content.art), content.playing),
                    LinearLayout.LayoutParams(dp(20), dp(16)),
                )
            }
            is IslandContent.Alert -> {
                addView(icon(content.icon, iconSize))
                addView(spacer())
                addView(
                    View(context).apply { background = rounded(GREEN, dp(4)) },
                    LinearLayout.LayoutParams(dp(8), dp(8)),
                )
            }
            is IslandContent.Live -> {
                addView(icon(content.icon, iconSize))
                addView(spacer())
                addView(compactStatus(content))
            }
            is IslandContent.Charging -> {
                addView(icon(context.getDrawable(R.drawable.ic_bolt), dp(18)))
                addView(label("충전 중", 13f, Color.WHITE))
                addView(spacer())
                addView(label("${content.level}%", 13f, GREEN, bold = true))
            }
            null -> Unit
        }
    }

    private fun expandedBody(content: IslandContent?): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        // 위쪽은 카메라 자리로 비워둔다.
        setPadding(dp(18), pillHeight, dp(18), 0)
        when (content) {
            is IslandContent.Music -> musicPlayer(content)
            is IslandContent.Alert -> alert(content)
            is IslandContent.Live -> live(content)
            else -> Unit
        }
    }

    private fun LinearLayout.musicPlayer(music: IslandContent.Music) {
        val accent = accentOf(music.art)
        addView(row().apply {
            addView(art(music.art, dp(52), dp(12)))
            addView(texts(music.title, music.artist), weighted())
            addView(Waveform(context, accent, music.playing), LinearLayout.LayoutParams(dp(26), dp(22)))
        })
        addView(
            ProgressLine(context, accent) { music.controls?.progress() },
            LinearLayout.LayoutParams(MATCH, dp(4)).apply { topMargin = dp(12) },
        )
        addView(row().apply {
            gravity = Gravity.CENTER
            addView(button(R.drawable.ic_prev, "이전 곡") { music.controls?.previous() })
            addView(
                if (music.playing) button(R.drawable.ic_pause, "일시정지") { music.controls?.toggle() }
                else button(R.drawable.ic_play, "재생") { music.controls?.toggle() }
            )
            addView(button(R.drawable.ic_next, "다음 곡") { music.controls?.next() })
        }, LinearLayout.LayoutParams(MATCH, dp(52)).apply { topMargin = dp(4) })
    }

    private fun LinearLayout.alert(alert: IslandContent.Alert) {
        addView(row().apply {
            addView(icon(alert.icon, dp(42)))
            addView(texts(alert.title, alert.text), weighted())
        })
        actionButtons(alert.actions)
    }

    private fun LinearLayout.live(live: IslandContent.Live) {
        addView(row().apply {
            addView(icon(live.icon, dp(42)))
            addView(texts(live.title, live.text), weighted())
            live.clock?.let { addView(ClockText(context, it, 24f)) }
        })
        live.progress?.let { value ->
            addView(
                ProgressLine(context, GREEN) { value },
                LinearLayout.LayoutParams(MATCH, dp(4)).apply { topMargin = dp(10) },
            )
        }
        actionButtons(live.actions)
    }

    /** 접힌 알약 오른쪽: 남은 시간, 짧은 안내, 진행률 순으로 있는 것을 보여준다. */
    private fun compactStatus(live: IslandContent.Live): View = when {
        live.clock != null -> ClockText(context, live.clock, 13f)
        live.short.isNotEmpty() -> label(live.short, 12f, GREEN, bold = true)
        live.progress != null -> label("${(live.progress * 100).toInt()}%", 13f, GREEN, bold = true)
        else -> View(context).apply {
            background = rounded(GREEN, dp(4))
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8))
        }
    }

    private fun LinearLayout.actionButtons(actions: List<AlertAction>) {
        if (actions.isEmpty()) return
        addView(row().apply {
            actions.forEachIndexed { i, action ->
                addView(label(action.label, 14f, Color.WHITE, bold = true).apply {
                    gravity = Gravity.CENTER
                    background = rounded(0xFF2C2C2E.toInt(), dp(18))
                    setOnClickListener { host.onAction(action) }
                }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { if (i > 0) marginStart = dp(8) })
            }
        }, LinearLayout.LayoutParams(MATCH, dp(36)).apply { topMargin = dp(12) })
    }

    // ── 작은 부품 ─────────────────────────────────────────

    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun spacer() = View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }

    private fun weighted() = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
        marginStart = dp(12)
        marginEnd = dp(12)
    }

    private fun texts(title: String, subtitle: String) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(title, 15f, Color.WHITE, bold = true))
        if (subtitle.isNotBlank()) addView(label(subtitle, 13f, 0xFFAEAEB2.toInt()))
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun icon(drawable: Drawable?, size: Int) = ImageView(context).apply {
        setImageDrawable(drawable)
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = rounded(Color.BLACK, size / 2)
        clipToOutline = true
        layoutParams = LinearLayout.LayoutParams(size, size)
    }

    private fun art(bitmap: Bitmap?, size: Int, radius: Int) = ImageView(context).apply {
        if (bitmap != null) {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(bitmap)
        } else {
            setPadding(size / 5, size / 5, size / 5, size / 5)
            setImageResource(R.drawable.ic_music)
        }
        background = rounded(0xFF3A3A3C.toInt(), radius)
        clipToOutline = true
        layoutParams = LinearLayout.LayoutParams(size, size)
    }

    private fun button(res: Int, description: String, onClick: () -> Unit) =
        ImageView(context).apply {
            setImageResource(res)
            contentDescription = description
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)).apply {
                marginStart = dp(10)
                marginEnd = dp(10)
            }
        }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    /** 앨범 아트의 평균색을 검은 배경에서도 보이게 밝힌다. */
    private fun accentOf(bitmap: Bitmap?): Int {
        val readable = bitmap?.copy(Bitmap.Config.ARGB_8888, false) ?: return GREEN
        val hsv = FloatArray(3)
        Color.colorToHSV(Bitmap.createScaledBitmap(readable, 1, 1, true).getPixel(0, 0), hsv)
        hsv[2] = 0.95f
        return Color.HSVToColor(hsv)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        /** 시스템 기본(약 0.4초)보다 짧게 잡아 살짝만 눌러도 펼쳐지게 한다. */
        const val LONG_PRESS_MS = 350L
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        val GREEN = 0xFF34D26B.toInt()
    }
}

/** 재생 중일 때 출렁이는 막대. 실제 소리를 분석하지는 않는다. */
@SuppressLint("ViewConstructor")
private class Waveform(context: Context, color: Int, private val playing: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    override fun onDraw(canvas: Canvas) {
        val bars = 4
        val barWidth = width / (bars * 2f - 1)
        val time = drawingTime / 160.0
        for (i in 0 until bars) {
            val level = if (playing) {
                0.3 + 0.7 * abs(sin(time + i * 1.3)) * (0.6 + 0.4 * sin(time * 0.37 + i))
            } else 0.25
            val h = (height * level).toFloat().coerceAtLeast(barWidth)
            val x = i * barWidth * 2
            canvas.drawRoundRect(
                x, (height - h) / 2, x + barWidth, (height + h) / 2,
                barWidth / 2, barWidth / 2, paint,
            )
        }
        // 배터리를 아끼려고 초당 약 20번만 다시 그린다.
        if (playing && isShown) postInvalidateDelayed(50)
    }
}

@SuppressLint("ViewConstructor")
private class ProgressLine(
    context: Context,
    color: Int,
    private val progress: () -> Float?,
) : View(context) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFF3A3A3C.toInt() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, track)
        val progress = progress() ?: return
        canvas.drawRoundRect(0f, 0f, width * progress, height.toFloat(), r, r, fill)
        if (isShown) postInvalidateDelayed(500)
    }
}

/** 초마다 스스로 바뀌는 시간. 화면에 보이지 않을 때는 멈춘다. */
@SuppressLint("ViewConstructor")
private class ClockText(context: Context, private val clock: LiveClock, size: Float) : TextView(context) {
    private val tick = Runnable { update() }

    init {
        textSize = size
        setTextColor(0xFFFFB340.toInt())
        setTypeface(typeface, Typeface.BOLD)
        fontFeatureSettings = "tnum" // 숫자 폭을 고정해 흔들리지 않게 한다.
        maxLines = 1
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        removeCallbacks(tick)
        if (visibility == VISIBLE) update()
    }

    private fun update() {
        val elapsed = SystemClock.elapsedRealtime() - clock.base
        val millis = if (clock.countDown) -elapsed else elapsed
        text = if (clock.countDown && millis <= 0) "종료" else DateUtils.formatElapsedTime(millis.coerceAtLeast(0) / 1000)
        postDelayed(tick, 1000 - Math.floorMod(elapsed, 1000L))
    }
}
