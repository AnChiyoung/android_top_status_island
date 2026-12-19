package com.topstatusisland.app

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.TextView

/**
 * 타이머·길 안내·배달처럼 한동안 계속되는 알림을 가려내고 필요한 값을 읽는다.
 *
 * 앱마다 만드는 방식이 달라, 표준 항목을 먼저 보고 없으면 알림이 직접 그린 화면에서 찾는다.
 */
class LiveNotificationReader(
    private val context: Context,
    private val loadIcon: (StatusBarNotification) -> Drawable?,
    private val actionsOf: (Notification) -> List<AlertAction>,
) {
    /** [alreadyLive]면 시계가 빠져도(타이머 일시정지 등) 계속 같은 항목으로 다룬다. */
    fun read(sbn: StatusBarNotification, alreadyLive: Boolean): IslandContent.Live? {
        val n = sbn.notification
        val extras = n.extras
        if (sbn.packageName in IGNORED || sbn.packageName == context.packageName) return null
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        if (n.category == Notification.CATEGORY_CALL || n.category == Notification.CATEGORY_TRANSPORT) return null
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null

        val custom = readCustomView(n)
        val clock = standardClock(n) ?: custom?.clock
        val progress = progressOf(n)
        val isLive = alreadyLive || clock != null || isPromoted(n) ||
            (sbn.isOngoing && (progress != null || n.category in LIVE_CATEGORIES || sbn.packageName in LIVE_PACKAGES))
        if (!isLive) return null

        val texts = listOfNotNull(
            extras.text(SAMSUNG_PRIMARY) ?: extras.text(Notification.EXTRA_TITLE),
            extras.text(SAMSUNG_SECONDARY) ?: extras.text(Notification.EXTRA_TEXT),
        ).ifEmpty { custom?.texts.orEmpty() }
        val title = texts.firstOrNull() ?: appName(sbn.packageName)

        return IslandContent.Live(
            key = sbn.key,
            title = title,
            text = texts.getOrNull(1).orEmpty(),
            short = (extras.text(SHORT_TEXT) ?: title).takeIf { it.length <= MAX_SHORT }.orEmpty(),
            icon = loadIcon(sbn),
            clock = clock,
            progress = progress,
            open = n.contentIntent,
            actions = actionsOf(n),
        )
    }

    private fun standardClock(n: Notification): LiveClock? {
        if (!n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) return null
        return LiveClock(
            base = SystemClock.elapsedRealtime() + (n.`when` - System.currentTimeMillis()),
            countDown = n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN),
        )
    }

    private fun progressOf(n: Notification): Float? {
        val max = n.extras.getInt(Notification.EXTRA_PROGRESS_MAX)
        if (max <= 0 || n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) return null
        return (n.extras.getInt(Notification.EXTRA_PROGRESS).toFloat() / max).coerceIn(0f, 1f)
    }

    /** Android 16의 실시간 알림, 삼성 나우 바용 알림 */
    private fun isPromoted(n: Notification): Boolean =
        (Build.VERSION.SDK_INT >= 36 && n.flags and Notification.FLAG_PROMOTED_ONGOING != 0) ||
            n.extras.getInt(SAMSUNG_STYLE) != 0

    private class CustomView(val clock: LiveClock?, val texts: List<String>)

    /** 시계 앱 타이머처럼 제목과 시간을 비워두고 직접 그린 화면만 보내는 알림을 읽는다. */
    @Suppress("DEPRECATION") // 커스텀 화면을 얻는 다른 방법이 없다.
    private fun readCustomView(n: Notification): CustomView? {
        val remote = n.contentView ?: n.bigContentView ?: return null
        val root = try {
            remote.apply(context, FrameLayout(context))
        } catch (e: RuntimeException) {
            Log.w("TopStatusIsland", "알림 화면을 읽지 못했습니다", e)
            return null
        }
        var clock: LiveClock? = null
        val texts = mutableListOf<String>()
        fun visit(view: View) {
            if (view.visibility != View.VISIBLE) return
            when (view) {
                is Chronometer -> if (clock == null) clock = LiveClock(view.base, view.isCountDown)
                is TextView -> view.text?.toString()?.takeIf { it.isNotBlank() }?.let(texts::add)
                is ViewGroup -> for (i in 0 until view.childCount) visit(view.getChildAt(i))
            }
        }
        visit(root)
        return CustomView(clock, texts)
    }

    private fun appName(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault("")

    private fun android.os.Bundle.text(key: String): String? =
        getCharSequence(key)?.toString()?.takeIf { it.isNotBlank() }

    companion object {
        /** 알림을 치워도 배달은 계속되므로 아일랜드에 남겨둘 앱 */
        val DELIVERY_PACKAGES = setOf("com.sampleapp", "com.coupang.mobile.eats", "com.fineapp.yogiyo") +
            // 개발용 빌드에서는 adb로 보낸 알림(cmd notification post)으로 시험할 수 있다.
            if (BuildConfig.DEBUG) setOf("com.android.shell") else emptySet()

        private const val MAX_SHORT = 7
        private const val SHORT_TEXT = "android.shortCriticalText"
        private const val SAMSUNG_STYLE = "android.ongoingActivityNoti.style"
        private const val SAMSUNG_PRIMARY = "android.ongoingActivityNoti.primaryInfo"
        private const val SAMSUNG_SECONDARY = "android.ongoingActivityNoti.secondaryInfo"

        /** 시스템 상태와 다운로드는 진행 중이어도 띄우지 않는다. */
        private val IGNORED = setOf(
            "android", "com.android.systemui", "com.android.providers.downloads",
            "com.android.vending", "com.sec.android.app.samsungapps",
        )
        private val LIVE_CATEGORIES = setOf(
            Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_STOPWATCH, Notification.CATEGORY_WORKOUT,
        )

        /** 종류를 밝히지 않아도 진행 중 알림이면 띄울 길 안내·배달 앱 */
        private val LIVE_PACKAGES = setOf(
            "com.skt.tmap.ku", "com.nhn.android.nmap", "com.google.android.apps.maps",
            "net.daum.android.map", "com.locnall.KimGiSa",
        ) + DELIVERY_PACKAGES
    }
}
