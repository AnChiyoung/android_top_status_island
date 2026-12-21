package com.topstatusisland.app

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Region
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent

/**
 * 아일랜드 창을 띄우는 서비스.
 *
 * 일반 오버레이(SYSTEM_ALERT_WINDOW)는 상태바 아래에 깔려 터치를 받지 못하므로,
 * 상태바 위에 그릴 수 있는 TYPE_ACCESSIBILITY_OVERLAY를 쓴다.
 */
class IslandOverlayService : AccessibilityService(), IslandView.Host {

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: Prefs
    private var island: IslandView? = null
    private var shownKey: String? = null
    private var mode = IslandMode.IDLE
    private var screenOn = true
    private var atHome = false
    private var switching = false

    private val params = LayoutParams(
        1, 1,
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or
            LayoutParams.FLAG_NOT_TOUCH_MODAL or
            LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        title = "TopStatusIsland"
        if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> IslandStore.show(
                    IslandContent.Charging(
                        getSystemService(BatteryManager::class.java)
                            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    )
                )
                Intent.ACTION_SCREEN_OFF -> { screenOn = false; updateVisibility() }
                Intent.ACTION_SCREEN_ON -> { screenOn = true; updateVisibility() }
            }
        }
    }

    private val prefsChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        applyGeometry()
    }

    override fun onServiceConnected() {
        if (island != null) return
        windowManager = getSystemService(WindowManager::class.java)
        prefs = Prefs(this)
        atHome = restoreAtHome()
        island = IslandView(this, this).also {
            it.visibility = View.GONE
            windowManager.addView(it, params)
        }
        applyGeometry()

        registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        prefs.raw.registerOnSharedPreferenceChangeListener(prefsChanged)
        IslandStore.onChange = ::refresh
        refresh()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        // 다시 켜는 곳은 시스템 설정 화면이므로 홈이 아닌 상태에서 시작하게 한다.
        saveAtHome(false)
        tearDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        tearDown()
        super.onDestroy()
    }

    private fun tearDown() {
        val view = island ?: return
        island = null
        IslandStore.onChange = null
        unregisterReceiver(receiver)
        prefs.raw.unregisterOnSharedPreferenceChangeListener(prefsChanged)
        windowManager.removeViewImmediate(view)
    }

    // ── 상태 ──────────────────────────────────────────────

    private fun refresh() {
        val content = IslandStore.current
        if (content?.key != shownKey) {
            shownKey = content?.key
            // 좌우로 넘길 때는 접힘·펼침 상태를 그대로 유지한다.
            if (!switching) mode = when (content) {
                null -> IslandMode.IDLE
                is IslandContent.Alert -> IslandMode.EXPANDED
                else -> IslandMode.COMPACT
            }
        }
        render()
    }

    private fun render() {
        val view = island ?: return
        view.render(IslandStore.current, mode)
        updateVisibility()
    }

    private fun updateVisibility() {
        val view = island ?: return
        val portrait = resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        val hasSomething = mode != IslandMode.IDLE || prefs.alwaysShow || view.isAnimating
        // 앱 안, 가로 모드, 화면 꺼짐에서는 숨긴다.
        view.visibility =
            if (atHome && screenOn && portrait && hasSomething) View.VISIBLE else View.GONE
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyGeometry()
    }

    // ── 위치 ──────────────────────────────────────────────

    private fun applyGeometry() {
        val view = island ?: return
        val density = resources.displayMetrics.density
        val hole = getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY)?.cutout?.boundingRectTop
            ?.takeUnless { it.isEmpty }

        val holeSize = hole?.let { minOf(it.width(), it.height()) } ?: (24 * density).toInt()
        // 갤럭시는 카메라가 아니라 화면 맨 위부터 이어지는 긴 네모를 알려준다.
        // 실제 카메라는 그 중심보다 조금 아래에 있어 3dp 내린다(S26 울트라에서 슬라이더로 맞춘 값).
        val drop = if (hole != null && hole.height() > hole.width() * 1.3f) 3 * density else 0f
        val centerY = (hole?.exactCenterY() ?: (20 * density)) + drop
        // 두께 슬라이더 6에 맞춘 값을 기본으로 삼았다(S26 울트라).
        val autoPill = holeSize.toFloat().coerceIn(31 * density, 48 * density) + BASE_EXTRA_HEIGHT_DP * density
        val pill = (autoPill + prefs.extraHeight * density).coerceAtLeast(20 * density).toInt()

        params.y = (centerY - pill / 2 + prefs.offsetY * density).toInt().coerceAtLeast(0)
        view.setGeometry(
            pill, holeSize, resources.displayMetrics.widthPixels,
            extraWidth = ((prefs.extraWidth + BASE_EXTRA_WIDTH_DP) * density).toInt(),
        )
        render()
    }

    // ── IslandView.Host ───────────────────────────────────

    /**
     * 터치를 받는 영역을 알약 크기에 맞춘다.
     *
     * 창 크기를 바꾸면 왼쪽 시작점이 함께 움직여 알약이 왼쪽에서 미끄러져 들어오는 것처럼 보인다.
     * 그래서 Android 13 이상에서는 창은 고정해 두고 터치 영역만 바꾼다.
     */
    override fun resizeWindow(width: Int, height: Int) {
        val view = island ?: return
        if (Build.VERSION.SDK_INT < 33) {
            params.width = width
            params.height = height
            windowManager.updateViewLayout(view, params)
            return
        }
        val screen = resources.displayMetrics.widthPixels
        params.width = screen
        params.height = (MAX_HEIGHT_DP * resources.displayMetrics.density).toInt()
        windowManager.updateViewLayout(view, params)
        val left = (screen - width) / 2
        view.rootSurfaceControl?.setTouchableRegion(Region(left, 0, left + width, height))
    }

    override fun onSettled() = updateVisibility()

    override fun onTap() {
        when (val content = IslandStore.current) {
            is IslandContent.Music -> {
                send(content.open)
                collapse()
            }
            is IslandContent.Live -> {
                send(content.open)
                collapse()
            }
            is IslandContent.Alert -> {
                send(content.open)
                if (content.sticky) collapse() else IslandStore.remove(content.key)
            }
            is IslandContent.Charging, null -> Unit
        }
    }

    override fun onLongPress() {
        val content = IslandStore.current ?: return
        if (mode != IslandMode.COMPACT || content is IslandContent.Charging) return
        // 배달 주소 같은 내용이 잠금 화면에서 보이지 않게 한다.
        if (content is IslandContent.Live && isLocked()) return
        mode = IslandMode.EXPANDED
        render()
    }

    override fun onSwipeUp() {
        val content = IslandStore.current
        val dismissible = (content is IslandContent.Alert && !content.sticky) ||
            // 알림이 이미 지워진 항목은 여기서만 치울 수 있다.
            (content is IslandContent.Live && mode == IslandMode.COMPACT && IslandStore.isKept(content.key))
        if (content != null && dismissible) IslandStore.remove(content.key) else collapse()
    }

    /** 알약이 상태바를 가리므로, 아래로 쓸면 원래처럼 알림창을 열어준다. */
    override fun onSwipeDown() {
        performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    }

    override fun onSwipeSide(direction: Int) {
        val view = island ?: return
        switching = true
        view.slideDirection = direction
        if (!IslandStore.step(direction)) view.nudge(direction)
        view.slideDirection = 0
        switching = false
    }

    override fun onOutsideTouch() {
        val content = IslandStore.current
        if (content is IslandContent.Music || content is IslandContent.Live) collapse()
    }

    private fun isLocked() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    override fun onAction(action: AlertAction) {
        val content = IslandStore.current ?: return
        send(action.intent)
        val alert = content as? IslandContent.Alert ?: return
        // 통화는 실제로 끝나 알림이 사라질 때 함께 닫힌다.
        if (!alert.sticky || action.intent == null) IslandStore.remove(alert.key)
    }

    private fun collapse() {
        if (mode != IslandMode.EXPANDED) return
        mode = IslandMode.COMPACT
        render()
    }

    private fun send(intent: PendingIntent?) {
        intent ?: return
        val options = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 34) {
            options.setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            )
        }
        try {
            intent.send(this, 0, null, null, null, null, options.toBundle())
        } catch (e: PendingIntent.CanceledException) {
            Log.w("TopStatusIsland", "이미 취소된 알림입니다", e)
        }
    }

    // ── 홈 화면 감지 ──────────────────────────────────────

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        // 알림창, 키보드, 팝업, 다른 앱의 떠 있는 창은 앱 전환이 아니므로 무시한다.
        if (!isActivity(ComponentName(pkg, cls))) return

        // 위치 조절과 미리보기를 해야 하므로 이 앱의 설정 화면에서는 계속 보여준다.
        val home = pkg == packageName || pkg == homePackage()
        if (home == atHome) return
        atHome = home
        saveAtHome(home)
        if (home) {
            updateVisibility()
            island?.popIn()
        } else {
            collapse()
            updateVisibility()
        }
    }

    /**
     * 서비스가 시작될 때는 지금 어떤 화면인지 알 수 없다.
     * 업데이트 등으로 다시 시작되면 마지막 상태를 이어받고, 재부팅 뒤에는 홈에서 시작한다고 본다.
     */
    private fun restoreAtHome(): Boolean {
        val saved = screenState
        if (!saved.contains(KEY_AT_HOME)) return false
        return saved.getInt(KEY_BOOT, -1) != bootCount() || saved.getBoolean(KEY_AT_HOME, false)
    }

    private fun saveAtHome(home: Boolean) =
        screenState.edit().putBoolean(KEY_AT_HOME, home).putInt(KEY_BOOT, bootCount()).apply()

    /** 위치 설정이 바뀐 것으로 오해하지 않도록 [Prefs]와 따로 저장한다. */
    private val screenState get() = getSharedPreferences("screen_state", MODE_PRIVATE)

    private fun bootCount() = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0)

    private fun isActivity(name: ComponentName) = try {
        packageManager.getActivityInfo(name, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun homePackage(): String? = packageManager.resolveActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        PackageManager.MATCH_DEFAULT_ONLY,
    )?.activityInfo?.packageName

    override fun onInterrupt() = Unit

    private companion object {
        /** 가장 큰 모양(음악 플레이어)에 애니메이션 여유를 더한 높이 */
        const val MAX_HEIGHT_DP = 240
        const val BASE_EXTRA_HEIGHT_DP = 6
        // 가로 길이 슬라이더 8에 맞춘 값을 기본으로 삼았다(S26 울트라).
        const val BASE_EXTRA_WIDTH_DP = 8
        const val KEY_AT_HOME = "atHome"
        const val KEY_BOOT = "boot"
    }
}
