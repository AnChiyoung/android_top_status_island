package com.topstatusisland.app

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** 알림과 재생 중인 미디어를 읽어 [IslandStore]에 넘긴다. */
class IslandNotificationService : NotificationListenerService() {

    private val liveReader by lazy { LiveNotificationReader(this, ::loadIcon, ::simpleActions) }
    private var controllers = emptyList<MediaController>()
    private val sessionsChanged =
        MediaSessionManager.OnActiveSessionsChangedListener { watch(it.orEmpty()) }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = publishMusic()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publishMusic()
    }

    override fun onListenerConnected() {
        val manager = getSystemService(MediaSessionManager::class.java)
        val self = ComponentName(this, javaClass)
        manager.removeOnActiveSessionsChangedListener(sessionsChanged)
        manager.addOnActiveSessionsChangedListener(sessionsChanged, self)
        watch(manager.getActiveSessions(self))
        // 이미 진행 중이던 타이머·길 안내도 이어서 보여준다.
        val active = activeNotifications.orEmpty().sortedBy { it.postTime }
        active.forEach { sbn -> liveReader.read(sbn, alreadyLive = false)?.let(IslandStore::setLive) }
        val recent = System.currentTimeMillis() - DELIVERY_RECENT_MS
        active.filter {
            it.packageName in LiveNotificationReader.DELIVERY_PACKAGES && !it.isOngoing && it.postTime > recent
        }.forEach(::updateDelivery)
    }

    override fun onListenerDisconnected() = release()

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        getSystemService(MediaSessionManager::class.java)
            .removeOnActiveSessionsChangedListener(sessionsChanged)
        controllers.forEach { it.unregisterCallback(mediaCallback) }
        controllers = emptyList()
        IslandStore.clear()
    }

    // ── 음악 ──────────────────────────────────────────────

    private fun watch(next: List<MediaController>) {
        controllers.forEach { it.unregisterCallback(mediaCallback) }
        controllers = next
        controllers.forEach { it.registerCallback(mediaCallback) }
        publishMusic()
    }

    private fun publishMusic() {
        IslandStore.setMusic(
            controllers
                .sortedByDescending { it.isPlaying }
                .mapNotNull(::toMusic)
                .distinctBy { it.source }
                // 재생 상태가 바뀌어도 좌우로 넘기는 순서는 그대로 유지한다.
                .sortedBy { it.source }
        )
    }

    private fun toMusic(c: MediaController): IslandContent.Music? {
        val meta = c.metadata ?: return null
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        if (title.isNullOrBlank()) return null
        val state = c.playbackState?.state
        if (state == null || state == PlaybackState.STATE_NONE || state == PlaybackState.STATE_STOPPED) return null
        return IslandContent.Music(
            source = c.packageName,
            title = title,
            artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            art = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART),
            playing = c.isPlaying,
            controls = SessionControls(c),
            open = c.sessionActivity ?: launchIntent(c.packageName),
        )
    }

    /** 실행 정보를 주지 않는 음악 앱은 앱 아이콘을 누른 것처럼 연다. */
    private fun launchIntent(pkg: String): PendingIntent? =
        packageManager.getLaunchIntentForPackage(pkg)?.let {
            PendingIntent.getActivity(this, pkg.hashCode(), it, PendingIntent.FLAG_IMMUTABLE)
        }

    private val MediaController.isPlaying
        get() = playbackState?.state == PlaybackState.STATE_PLAYING

    private data class SessionControls(val c: MediaController) : MusicControls {
        override fun toggle() {
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
            else c.transportControls.play()
        }

        override fun next() = c.transportControls.skipToNext()
        override fun previous() = c.transportControls.skipToPrevious()

        override fun progress(): Float? {
            val state = c.playbackState ?: return null
            val total = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            if (total <= 0) return null
            var position = state.position.toFloat()
            if (state.state == PlaybackState.STATE_PLAYING) {
                position += (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed
            }
            return (position / total).coerceIn(0f, 1f)
        }
    }

    // ── 알림 ──────────────────────────────────────────────

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) {
        val n = sbn.notification
        val isCall = n.category == Notification.CATEGORY_CALL
        if (!isCall) {
            liveReader.read(sbn, IslandStore.isLive(sbn.key))?.let {
                // 진짜 진행 중 알림이 오면 일반 알림으로 만든 항목을 대신한다.
                IslandStore.remove(deliveryKey(sbn.packageName))
                IslandStore.setLive(it)
                return
            }
        }
        if (sbn.packageName in LiveNotificationReader.DELIVERY_PACKAGES) updateDelivery(sbn)
        if (!isCall && !shouldShow(sbn, rankingMap)) return
        // 잠금 화면에서는 알림 내용을 노출하지 않는다.
        if (!isCall && getSystemService(KeyguardManager::class.java).isKeyguardLocked) return

        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        IslandStore.show(
            IslandContent.Alert(
                key = sbn.key,
                title = title.ifBlank { text },
                text = if (title.isBlank()) "" else text,
                icon = loadIcon(sbn),
                open = n.contentIntent,
                actions = simpleActions(n),
                // 부재중 전화처럼 이미 끝난 통화 알림은 일반 알림으로 다룬다.
                sticky = isCall && sbn.isOngoing,
            )
        )
    }

    /** 글자 입력이 필요한 답장 액션은 아직 지원하지 않는다. */
    private fun simpleActions(n: Notification) = n.actions.orEmpty()
        .filter { it.remoteInputs.isNullOrEmpty() && it.actionIntent != null && !it.title.isNullOrBlank() }
        .take(2)
        .map { AlertAction(it.title.toString(), it.actionIntent) }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        val clearedByUser = reason == REASON_CANCEL || reason == REASON_CANCEL_ALL
        if (clearedByUser && sbn.packageName in LiveNotificationReader.DELIVERY_PACKAGES &&
            IslandStore.keepLive(sbn.key)
        ) return
        IslandStore.remove(sbn.key)
    }

    /**
     * 배달 앱은 진행 중 알림을 한 번만 보내고 이후 소식은 일반 알림으로 보내기도 한다.
     * 떠 있는 배달 항목에 반영하고, 없으면 새로 만든다.
     */
    private fun updateDelivery(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val message = "$title $text"
        if (DELIVERY_AD.containsMatchIn(message)) return

        val live = IslandStore.liveOf(sbn.packageName)
        if (DELIVERY_DONE.containsMatchIn(message)) {
            live?.let { IslandStore.remove(it.key) }
            return
        }
        if (!DELIVERY_STATUS.containsMatchIn(message)) return

        val key = live?.key ?: deliveryKey(sbn.packageName)
        // 알림이 떠 있는 항목은 그 알림이 사라질 때 함께 정리된다.
        val hasNotification = live != null && !IslandStore.isKept(key)
        val shownTitle = title.ifBlank { text }
        val shownText = if (title.isBlank()) "" else text
        IslandStore.setLive(
            live?.copy(title = shownTitle, text = shownText, short = "", open = n.contentIntent ?: live.open)
                ?: IslandContent.Live(
                    key = key, title = shownTitle, text = shownText, short = "", icon = loadIcon(sbn),
                    clock = null, progress = null, open = n.contentIntent, actions = emptyList(),
                )
        )
        if (!hasNotification) IslandStore.keepLive(key)
    }

    /** 일반 알림만 보고 만든 배달 항목의 키. [IslandStore.liveOf]가 찾을 수 있는 형식이다. */
    private fun deliveryKey(pkg: String) = "delivery|$pkg"

    private companion object {
        /** 다시 시작할 때 이보다 오래된 배달 소식은 무시한다. */
        const val DELIVERY_RECENT_MS = 60 * 60_000L
        val DELIVERY_AD = Regex("광고|쿠폰|할인|혜택|이벤트|리뷰")
        val DELIVERY_DONE = Regex("배달.{0,6}완료(?!.{0,3}예정)|(음식|주문).{0,8}도착했|(주문|배달).{0,6}취소")
        val DELIVERY_STATUS = Regex("주문|조리|음식|접수|픽업|라이더|배달|출발|도착")
    }

    private fun shouldShow(sbn: StatusBarNotification, rankingMap: RankingMap): Boolean {
        val n = sbn.notification
        if (sbn.isOngoing || sbn.packageName == packageName) return false
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (n.category == Notification.CATEGORY_TRANSPORT) return false
        val ranking = Ranking()
        if (!rankingMap.getRanking(sbn.key, ranking)) return false
        // 방해 금지 모드와 "무음" 알림 설정을 따른다.
        return ranking.matchesInterruptionFilter() &&
            ranking.importance >= NotificationManager.IMPORTANCE_DEFAULT
    }

    private fun loadIcon(sbn: StatusBarNotification): Drawable? =
        sbn.notification.getLargeIcon()?.loadDrawable(this)
            ?: runCatching { packageManager.getApplicationIcon(sbn.packageName) }.getOrNull()
            ?: sbn.notification.smallIcon?.loadDrawable(this)
}
