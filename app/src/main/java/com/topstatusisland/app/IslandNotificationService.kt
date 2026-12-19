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
        activeNotifications.orEmpty().forEach { sbn -> liveReader.read(sbn, alreadyLive = false)?.let(IslandStore::setLive) }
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
                IslandStore.setLive(it)
                return
            }
        }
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

    override fun onNotificationRemoved(sbn: StatusBarNotification) = IslandStore.remove(sbn.key)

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
