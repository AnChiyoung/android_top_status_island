package com.topstatusisland.app

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper

/** 아일랜드에 띄울 수 있는 내용. [key]가 같으면 같은 항목의 갱신으로 본다. */
sealed interface IslandContent {
    val key: String

    /** [source]는 재생 중인 앱. 앱마다 하나씩 따로 다룬다. */
    data class Music(
        val source: String,
        val title: String,
        val artist: String,
        val art: Bitmap?,
        val playing: Boolean,
        val controls: MusicControls?,
        val open: PendingIntent? = null,
    ) : IslandContent {
        override val key = "music:$source"
    }

    /** 일반 알림과 통화. [sticky]면 시간이 지나도 사라지지 않는다. */
    data class Alert(
        override val key: String,
        val title: String,
        val text: String,
        val icon: Drawable?,
        val open: PendingIntent?,
        val actions: List<AlertAction>,
        val sticky: Boolean,
    ) : IslandContent

    /** 타이머, 길 안내, 배달처럼 한동안 계속되는 알림 */
    data class Live(
        override val key: String,
        val title: String,
        val text: String,
        /** 접힌 알약에 넣을 짧은 글자 (예: 200m) */
        val short: String,
        val icon: Drawable?,
        val clock: LiveClock?,
        /** 0..1, 없으면 null */
        val progress: Float?,
        val open: PendingIntent?,
        val actions: List<AlertAction>,
    ) : IslandContent

    data class Charging(val level: Int) : IslandContent {
        override val key = "charging"
    }
}

/** [base]는 SystemClock.elapsedRealtime 기준의 끝나는(카운트다운) 또는 시작한 시각 */
data class LiveClock(val base: Long, val countDown: Boolean)

/** [intent]가 null이면 누르는 즉시 닫히기만 한다(미리보기용). */
class AlertAction(val label: String, val intent: PendingIntent?)

interface MusicControls {
    fun toggle()
    fun next()
    fun previous()

    /** 0..1, 길이를 모르면 null */
    fun progress(): Float?
}

/** 두 서비스와 설정 화면이 공유하는 상태. 메인 스레드에서만 접근한다. */
object IslandStore {
    private const val TRANSIENT_MS = 5_000L
    private const val KEPT_MS = 90 * 60_000L
    const val DEMO_KEY = "demo"
    private const val PAUSED_MUSIC_MS = 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private var call: IslandContent.Alert? = null
    private var transient: IslandContent? = null
    private var musics = emptyList<IslandContent.Music>()
    private var demoMusic: IslandContent.Music? = null
    private val lives = LinkedHashMap<String, IslandContent.Live>()

    private val clearTransient = Runnable { transient = null; changed() }
    private val clearMusic = Runnable { musics = emptyList(); changed() }

    /** 좌우로 쓸어 고른 항목. null이면 우선순위를 따른다. */
    private var selected: String? = null

    /** 오버레이 서비스가 켜져 있을 때만 설정된다. */
    var onChange: (() -> Unit)? = null

    /** 좌우로 넘겨볼 수 있는, 진행 중인 항목들 */
    private val ongoing: List<IslandContent>
        get() = listOfNotNull(call) + lives.values + (demoMusic?.let { listOf(it) } ?: musics)

    /** 우선순위: 통화 > 방금 온 알림·충전 > 쓸어서 고르거나 가장 최근에 시작한 항목 > 나머지 */
    val current: IslandContent?
        get() {
            val pinned = ongoing.find { it.key == selected }
            val activeCall = call
            if (activeCall != null && (pinned == null || pinned.key == activeCall.key)) return activeCall
            return transient ?: pinned ?: demoMusic ?: musics.find { it.playing }
                ?: lives.values.lastOrNull() ?: musics.firstOrNull()
        }

    /** 다음(1) 또는 이전(-1) 항목으로 넘긴다. 넘길 것이 없으면 false. */
    fun step(direction: Int): Boolean {
        val items = ongoing
        val index = items.indexOfFirst { it.key == current?.key }
        if (index < 0 || items.size < 2) return false
        selected = items[(index + direction).mod(items.size)].key
        changed()
        return true
    }

    fun show(content: IslandContent) {
        if (content is IslandContent.Alert && content.sticky) {
            // 새 전화는 다른 것을 보고 있었더라도 앞으로 가져온다.
            if (call?.key != content.key) selected = null
            call = content
        } else {
            transient = content
            handler.removeCallbacks(clearTransient)
            handler.postDelayed(clearTransient, TRANSIENT_MS)
        }
        changed()
    }

    fun isLive(key: String) = key in lives

    /** 알림은 지워졌지만 계속 보여주는 항목과, 언젠가 치우기 위한 예약 */
    private val kept = HashMap<String, Runnable>()

    fun isKept(key: String) = key in kept

    /** 해당 앱의 진행 중 항목. 알림 키는 "사용자|패키지|..." 형식이다. */
    fun liveOf(pkg: String) = lives.values.lastOrNull { it.key.split('|').getOrNull(1) == pkg }

    /** 사용자가 알림만 치운 항목을 남겨둔다. 끝났다는 신호가 없을 수 있어 시간 제한을 둔다. */
    fun keepLive(key: String): Boolean {
        if (key !in lives) return false
        release(key)
        val expire = Runnable { remove(key) }
        kept[key] = expire
        handler.postDelayed(expire, KEPT_MS)
        return true
    }

    private fun release(key: String) {
        kept.remove(key)?.let(handler::removeCallbacks)
    }

    fun setLive(live: IslandContent.Live) {
        release(live.key)
        // 새로 시작한 것을 앞으로 가져온다. 이후 갱신은 보고 있던 화면을 바꾸지 않는다.
        if (lives.put(live.key, live) == null && call == null) selected = live.key
        changed()
    }

    /**
     * 재생 중이거나 일시정지된 앱 전체를 받는다.
     * 하나라도 재생 중이면 멈춘 앱도 넘겨볼 수 있고, 모두 멈추면 잠시 뒤 함께 사라진다.
     */
    fun setMusic(next: List<IslandContent.Music>) {
        if (next == musics) return
        val playing = next.any { it.playing }
        // 멈춰 있는 플레이어가 뒤늦게 나타나는 것을 막는다.
        if (!playing && musics.isEmpty()) return

        val wasPlaying = musics.filter { it.playing }.map { it.key }
        val started = next.find { it.playing && it.key !in wasPlaying }
        // 새로 재생을 시작한 앱을 앞으로 가져온다. 통화 중에는 통화를 유지한다.
        if (started != null && call == null) selected = started.key

        musics = next
        if (playing || next.isEmpty()) {
            handler.removeCallbacks(clearMusic)
        } else if (wasPlaying.isNotEmpty()) {
            handler.postDelayed(clearMusic, PAUSED_MUSIC_MS)
        }
        changed()
    }

    /** 미리보기. 실제 재생 중인 음악을 지우지 않고 그 위에 잠시 덮는다. */
    fun showDemoMusic(value: IslandContent.Music) {
        demoMusic = value
        changed()
    }

    /** 미리보기로 띄운 것만 지우고 실제 내용으로 되돌린다. */
    fun endDemo() {
        demoMusic = null
        lives.keys.removeAll { it.startsWith(DEMO_KEY) }
        if (call?.key?.startsWith(DEMO_KEY) == true) call = null
        if (transient?.key?.startsWith(DEMO_KEY) == true) transient = null
        changed()
    }

    fun remove(key: String) {
        val before = current
        if (call?.key == key) call = null
        lives.remove(key)
        release(key)
        if (transient?.key == key) {
            transient = null
            handler.removeCallbacks(clearTransient)
        }
        if (current != before) changed()
    }

    fun clear() {
        handler.removeCallbacksAndMessages(null)
        call = null
        transient = null
        musics = emptyList()
        lives.clear()
        kept.clear()
        selected = null
        demoMusic = null
        changed()
    }

    private fun changed() {
        onChange?.invoke()
    }
}
