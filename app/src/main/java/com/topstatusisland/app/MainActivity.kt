package com.topstatusisland.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Window
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** 권한 안내, 위치 조절, 미리보기를 모아둔 설정 화면. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var overlayButton: Button
    private lateinit var listenerButton: Button

    @SuppressLint("UseSwitchCompatOrMaterialCode") // 외부 라이브러리 없이 유지한다.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        prefs = Prefs(this)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(40), dp(24), dp(40))
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(page)
        })

        // 밝은 테마에서 상태바 글씨를 어둡게 한다.
        if (!resources.configuration.isNightModeActive) {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            window.insetsController?.setSystemBarsAppearance(light, light)
        }

        page.text(getString(R.string.app_name), 28f)

        page.text("1. 권한 켜기", 18f)
        overlayButton = page.button("") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        listenerButton = page.button("") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        page.text(
            "스위치를 켤 수 없으면 설정 > 애플리케이션 > android_top_status_island > 오른쪽 위 ⋮ 에서 " +
                "'제한된 설정 허용'을 먼저 누르세요.",
            13f,
        )

        page.text("2. 위치 맞추기", 18f)
        page.slider("세로 위치", -20, 20, prefs.offsetY) { prefs.offsetY = it }
        page.slider("두께", -10, 14, prefs.extraHeight) { prefs.extraHeight = it }
        page.slider("가로 길이", -40, 60, prefs.extraWidth) { prefs.extraWidth = it }
        page.addView(Switch(this).apply {
            text = "내용이 없을 때도 표시"
            isChecked = prefs.alwaysShow
            setOnCheckedChangeListener { _, on -> prefs.alwaysShow = on }
        })

        page.text("3. 미리보기", 18f)
        page.button("음악") { demo { IslandStore.showDemoMusic(demoMusic(true)) } }
        page.button("알림") {
            demo { IslandStore.show(demoAlert(IslandStore.DEMO_KEY, "민지", "오늘 저녁 7시 어때?", emptyList(), false)) }
        }
        page.button("전화") {
            demo {
                val actions = listOf(AlertAction("거절", null), AlertAction("받기", null))
                IslandStore.show(demoAlert(IslandStore.DEMO_KEY + "-call", "엄마", "전화가 왔어요", actions, true))
            }
        }
        page.button("타이머") {
            demo {
                val end = LiveClock(SystemClock.elapsedRealtime() + 5 * 60_000, countDown = true)
                IslandStore.setLive(demoLive("timer", "타이머", "라면", "", end, null))
            }
        }
        page.button("길 안내") {
            demo { IslandStore.setLive(demoLive("navi", "200m", "강남역 방면으로 우회전", "200m", null, null)) }
        }
        page.button("배달") {
            demo { IslandStore.setLive(demoLive("food", "배달 중이에요", "12분 후 도착 예정", "12분", null, 0.7f)) }
        }
        page.button("충전") { demo { IslandStore.show(IslandContent.Charging(82)) } }
        page.button("미리보기 지우기") { IslandStore.endDemo() }
    }

    override fun onResume() {
        super.onResume()
        overlayButton.text = status(
            "아일랜드 표시 (접근성)",
            isEnabled("enabled_accessibility_services", IslandOverlayService::class.java),
        )
        listenerButton.text = status(
            "알림·음악 읽기 (알림 접근)",
            isEnabled("enabled_notification_listeners", IslandNotificationService::class.java),
        )
    }

    override fun onStop() {
        super.onStop()
        // 가짜 내용이 홈 화면까지 따라가 실제 음악을 가리지 않게 한다.
        IslandStore.endDemo()
    }

    private fun status(name: String, on: Boolean) = if (on) "✓ $name" else "$name 켜기"

    private fun isEnabled(setting: String, service: Class<*>): Boolean =
        Settings.Secure.getString(contentResolver, setting).orEmpty().split(':')
            .any { ComponentName.unflattenFromString(it) == ComponentName(this, service) }

    // ── 미리보기 데이터 ───────────────────────────────────

    private fun demo(show: () -> Unit) {
        if (IslandStore.onChange == null) {
            Toast.makeText(this, "먼저 접근성 권한을 켜주세요", Toast.LENGTH_SHORT).show()
        } else {
            show()
        }
    }

    private val demoArt by lazy {
        Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawPaint(Paint().apply {
                shader = LinearGradient(
                    0f, 0f, 200f, 200f,
                    0xFFFF6B9D.toInt(), 0xFF7C4DFF.toInt(), Shader.TileMode.CLAMP,
                )
            })
        }
    }

    private fun demoMusic(playing: Boolean): IslandContent.Music {
        val start = SystemClock.elapsedRealtime()
        return IslandContent.Music(IslandStore.DEMO_KEY, "밤 산책", "미리보기 아티스트", demoArt, playing, object : MusicControls {
            override fun toggle() = IslandStore.showDemoMusic(demoMusic(!playing))
            override fun next() = Unit
            override fun previous() = Unit
            override fun progress() =
                if (playing) 0.3f + (SystemClock.elapsedRealtime() - start) % 120_000 / 180_000f else 0.3f
        })
    }

    private fun demoAlert(
        key: String, title: String, text: String, actions: List<AlertAction>, sticky: Boolean,
    ) = IslandContent.Alert(key, title, text, getDrawable(R.drawable.ic_launcher), null, actions, sticky)

    private fun demoLive(
        id: String, title: String, text: String, short: String, clock: LiveClock?, progress: Float?,
    ) = IslandContent.Live(
        "${IslandStore.DEMO_KEY}-$id", title, text, short,
        getDrawable(R.drawable.ic_launcher), clock, progress, null, emptyList(),
    )

    // ── 화면 부품 ─────────────────────────────────────────

    private fun LinearLayout.text(value: String, size: Float) = addView(TextView(context).apply {
        text = value
        textSize = size
        setPadding(0, if (size > 14f) dp(20) else dp(4), 0, dp(8))
    })

    private fun LinearLayout.button(label: String, onClick: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        background = buttonBackground()
        stateListAnimator = null // 기본 그림자를 없애 평평하게 보이게 한다.
        setOnClickListener { onClick() }
    }.also {
        val width = LinearLayout.LayoutParams.MATCH_PARENT
        val height = LinearLayout.LayoutParams.WRAP_CONTENT
        addView(it, LinearLayout.LayoutParams(width, height).apply { bottomMargin = dp(BUTTON_GAP_DP) })
    }

    private fun buttonBackground(): RippleDrawable {
        val night = resources.configuration.isNightModeActive
        val shape = GradientDrawable().apply {
            cornerRadius = dp(BUTTON_RADIUS_DP).toFloat()
            setColor(if (night) 0xFF2E3036.toInt() else 0xFFDADCE3.toInt())
        }
        val ripple = if (night) 0x33FFFFFF else 0x22000000
        return RippleDrawable(ColorStateList.valueOf(ripple), shape, null)
    }

    private fun LinearLayout.slider(
        label: String, min: Int, max: Int, value: Int, onChange: (Int) -> Unit,
    ) {
        val caption = TextView(context).apply { text = "$label: $value" }
        addView(caption)
        addView(SeekBar(context).apply {
            this.min = min
            this.max = max
            progress = value
            contentDescription = label
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, v: Int, fromUser: Boolean) {
                    caption.text = "$label: $v"
                    if (fromUser) onChange(v)
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        })
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val BUTTON_RADIUS_DP = 12
        const val BUTTON_GAP_DP = 8
    }
}
