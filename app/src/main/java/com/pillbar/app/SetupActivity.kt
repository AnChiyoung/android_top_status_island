package com.pillbar.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

/**
 * 처음 실행할 때 한 화면에 한 단계씩 보여 주는 시작 설정.
 * 소개 → 접근성 → 알림 접근 → 상태표시줄 아이콘 → 알림 팝업 → 완료 순서로 넘어간다.
 */
class SetupActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var dots: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var art: SetupArt
    private lateinit var badge: TextView
    private lateinit var title: TextView
    private lateinit var body: TextView
    private lateinit var hint: TextView
    private lateinit var primary: Button
    private lateinit var secondary: Button

    /** 0 = 소개, 1..4 = SetupStep, 5 = 완료 */
    private var page = 0
    /** 설정 화면으로 보낸 단계. 돌아오면 결과를 확인한다. */
    private var waiting: SetupStep? = null
    private val skipped = mutableSetOf<SetupStep>()
    /** 뒤로 가기로 돌아갈 이전 화면들 */
    private val history = ArrayList<Int>()
    /** 메인 화면에서 특정 단계만 열었는지. 이때는 뒤로 가면 메인으로 돌아간다. */
    private val fromMain get() = intent.getStringExtra(EXTRA_STEP) != null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        prefs = Prefs(this)
        dots = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        art = SetupArt(this)
        badge = text(13f, ACCENT, bold = true)
        title = text(26f, INK, bold = true).apply { setLineSpacing(0f, 1.15f) }
        body = text(15.5f, SUB).apply { setLineSpacing(0f, 1.35f) }
        hint = text(13.5f, WARN).apply { visibility = View.GONE }
        primary = button(filled = true)
        secondary = button(filled = false)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(art, LinearLayout.LayoutParams(-1, dp(180)))
            addView(badge, margins(top = 22))
            addView(title, margins(top = 8))
            addView(body, margins(top = 14))
            addView(hint, margins(top = 14))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
            addView(dots, LinearLayout.LayoutParams(-1, dp(20)))
            // 설명이 길어도 버튼 위 여백이 줄지 않도록 내용만 스크롤한다.
            addView(ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(content)
            }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(16) })
            addView(primary, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(28) })
            addView(secondary, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        }
        // fitsSystemWindows 가 안쪽 여백을 덮어쓰지 않게 바깥 틀에만 건다.
        setContentView(FrameLayout(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(BG)
            addView(root)
        })
        window.setBackgroundDrawable(ColorDrawable(BG))
        @Suppress("DEPRECATION")
        window.navigationBarColor = BG
        // 화면을 붙인 뒤에야 insetsController 를 쓸 수 있다(그 전에는 기기에 따라 죽는다).
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(light, light)

        if (savedInstanceState != null) {
            page = savedInstanceState.getInt(STATE_PAGE)
            waiting = savedInstanceState.getString(STATE_WAITING)?.let(SetupStep::valueOf)
            savedInstanceState.getStringArrayList(STATE_SKIPPED)?.mapTo(skipped, SetupStep::valueOf)
            savedInstanceState.getIntegerArrayList(STATE_HISTORY)?.let(history::addAll)
        } else {
            val start = intent.getStringExtra(EXTRA_STEP)?.let(SetupStep::valueOf)
            page = when {
                start != null -> start.ordinal + 1
                !prefs.setupSeen -> 0
                else -> nextPage(0)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::goBack)
        }
        bind(animate = false)
    }

    /** Android 12 이하에서만 불린다. 그 위 버전은 onCreate 에서 등록한 콜백을 쓴다. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goBack()

    /** 이전 단계로 돌아간다. 첫 화면이면 메인 화면을 거치지 않고 앱을 나간다. */
    private fun goBack() {
        val previous = history.removeLastOrNull()
        when {
            previous != null -> {
                waiting = null
                page = previous
                step()?.let(skipped::remove)
                bind(animate = true)
            }
            fromMain -> finish()
            else -> moveTaskToBack(true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PAGE, page)
        outState.putString(STATE_WAITING, waiting?.name)
        outState.putStringArrayList(STATE_SKIPPED, ArrayList(skipped.map { it.name }))
        outState.putIntegerArrayList(STATE_HISTORY, history)
    }

    override fun onResume() {
        super.onResume()
        val step = waiting ?: return
        if (step.isDone(this, prefs)) {
            waiting = null
            go(nextPage(page))
        } else {
            bind(animate = false) // 삼성 설정은 돌아오면 바꿨는지 묻는다.
        }
    }

    // ── 화면 ───────────────────────────────────────────────

    private fun step(): SetupStep? = SetupStep.entries.getOrNull(page - 1)

    /** 지금 이후로 아직 안 끝난 첫 단계. 없으면 완료 화면. */
    private fun nextPage(from: Int): Int =
        SetupStep.entries.firstOrNull { it.ordinal + 1 > from && !it.isDone(this, prefs) }
            ?.let { it.ordinal + 1 } ?: DONE_PAGE

    private fun go(target: Int) {
        history += page
        page = target
        bind(animate = true)
    }

    private fun bind(animate: Boolean) {
        if (animate) {
            content.animate().alpha(0f).translationX(-dp(24).toFloat()).setDuration(140).withEndAction {
                fill()
                content.translationX = dp(32).toFloat()
                content.animate().alpha(1f).translationX(0f).setDuration(260)
                    .setInterpolator(DecelerateInterpolator()).start()
            }.start()
        } else {
            fill()
        }
        drawDots()
    }

    private fun fill() {
        val step = step()
        hint.visibility = View.GONE
        when {
            page == 0 -> {
                art.kind = SetupArt.Kind.WELCOME
                badge.text = "PillBar"
                title.text = "카메라 옆에\n작은 알약을 띄워요"
                body.text = "음악, 알림, 타이머, 배달, 길 안내를 카메라 주변 알약에서 바로 볼 수 있어요.\n\n" +
                    "위 그림을 눌러 보세요. 실제 PillBar도 길게 누르면 펼쳐져요."
                primary.text = "시작하기"
                primary.setOnClickListener {
                    prefs.setupSeen = true
                    go(nextPage(0))
                }
                secondary.text = "나중에 할게요"
                secondary.setOnClickListener { finishSetup() }
            }
            step == null -> {
                art.kind = SetupArt.Kind.DONE
                badge.text = "완료"
                title.text = if (skipped.isEmpty()) "준비됐어요" else "거의 다 됐어요"
                body.text = if (skipped.isEmpty()) {
                    "홈 화면으로 나가면 카메라 옆에 PillBar가 보여요.\n\n위치와 크기는 다음 화면에서 맞출 수 있어요."
                } else {
                    "건너뛴 단계: " + skipped.sortedBy { it.ordinal }.joinToString(", ") { it.label } +
                        "\n\n앱을 다시 열면 남은 단계를 이어서 안내해요."
                }
                primary.text = "완료"
                primary.setOnClickListener { finishSetup() }
                secondary.text = ""
                secondary.setOnClickListener(null)
            }
            else -> fillStep(step)
        }
        secondary.visibility = if (secondary.text.isEmpty()) View.INVISIBLE else View.VISIBLE
    }

    private fun fillStep(step: SetupStep) {
        art.kind = SetupArt.Kind.valueOf(step.name)
        badge.text = "${step.ordinal + 1} / ${SetupStep.entries.size}단계"
        title.text = step.title
        body.text = step.body
        val back = waiting == step
        when {
            back && step.manual -> {
                title.text = if (step == SetupStep.STATUS_ICONS) "'표시 안 함'으로 바꾸셨나요?" else "'알림 팝업'을 끄셨나요?"
                primary.text = "네, 바꿨어요"
                primary.setOnClickListener {
                    waiting = null
                    step.markDone(prefs)
                    go(nextPage(page))
                }
                secondary.text = "설정 다시 열기"
                secondary.setOnClickListener { openStep(step) }
            }
            else -> {
                if (back) {
                    // 안내가 길어지지 않게 설명은 켜는 방법만 남긴다.
                    body.text = step.body.substringAfterLast("\n\n")
                    hint.text = "아직 꺼져 있어요. 스위치가 안 켜지면 설정 > 애플리케이션 > PillBar > ⋮ 에서 " +
                        "'제한된 설정 허용'을 먼저 눌러 주세요."
                    hint.visibility = View.VISIBLE
                }
                primary.text = step.action
                primary.setOnClickListener { openStep(step) }
                secondary.text = if (step.manual) "건너뛰기" else "동의하지 않고 넘어가기"
                secondary.setOnClickListener {
                    waiting = null
                    skipped += step
                    go(nextPage(page))
                }
            }
        }
    }

    private fun openStep(step: SetupStep) {
        waiting = step
        step.open(this)
    }

    private fun finishSetup() {
        prefs.setupSeen = true
        finish()
    }

    private fun drawDots() {
        dots.removeAllViews()
        for (i in 0..DONE_PAGE) {
            val on = i == page
            dots.addView(View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(3).toFloat()
                    setColor(if (i <= page) INK else 0xFFD8DBE3.toInt())
                }
            }, LinearLayout.LayoutParams(dp(if (on) 22 else 6), dp(6)).apply { marginEnd = dp(6) })
        }
    }

    // ── 부품 ───────────────────────────────────────────────

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, 700, false)
    }

    private fun button(filled: Boolean) = Button(this).apply {
        isAllCaps = false
        textSize = 16f
        stateListAnimator = null
        typeface = Typeface.create(Typeface.DEFAULT, if (filled) 700 else 500, false)
        setTextColor(if (filled) 0xFFFFFFFF.toInt() else SUB)
        val shape = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (filled) INK else 0x00000000)
        }
        background = RippleDrawable(ColorStateList.valueOf(if (filled) 0x33FFFFFF else 0x14000000), shape, shape)
    }

    private fun margins(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val DONE_PAGE = 5
        private const val EXTRA_STEP = "step"
        private const val STATE_PAGE = "page"
        private const val STATE_WAITING = "waiting"
        private const val STATE_SKIPPED = "skipped"
        private const val STATE_HISTORY = "history"

        const val BG = 0xFFF6F7FB.toInt()
        const val INK = 0xFF15171C.toInt()
        const val SUB = 0xFF5E6472.toInt()
        private const val ACCENT = 0xFF3D6BFF.toInt()
        private const val WARN = 0xFFD9480F.toInt()

        /** step 을 주면 그 단계부터, 없으면 처음 또는 남은 단계부터 시작한다. */
        fun intent(context: Context, step: SetupStep? = null) =
            Intent(context, SetupActivity::class.java).putExtra(EXTRA_STEP, step?.name)
    }
}
