package com.topstatusisland.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast

/** 처음 실행할 때 차례로 안내하는 설정 단계. */
enum class SetupStep(
    val label: String,
    val title: String,
    val body: String,
    /** 설정 화면이 열릴 때 아래에 잠깐 띄우는 짧은 안내 */
    val toast: String,
    val action: String,
    /** 앱이 결과를 읽을 수 없어 사용자에게 바꿨는지 물어보는 단계 */
    val manual: Boolean,
) {
    ACCESSIBILITY(
        "PillBar 표시 (접근성)",
        "PillBar를 띄울게요",
        "카메라 주변에 PillBar를 그리고, 다른 앱을 열면 숨기려고 접근성 서비스를 사용해요.\n\n" +
            "어떤 앱이 열렸는지만 확인하고 화면 내용은 읽지 않아요. 아무것도 기록하거나 밖으로 보내지 않아요.\n\n" +
            "켜는 방법\n① 설정에서 '설치된 앱' 누르기\n② 'PillBar' 누르기\n③ 스위치를 켜고 '허용' 누르기",
        "'설치된 앱' → 'PillBar' → 스위치를 켜 주세요",
        "동의하고 켜기",
        false,
    ),
    LISTENER(
        "알림·음악 읽기 (알림 접근)",
        "알림을 PillBar로 보여 드릴게요",
        "음악, 전화, 메시지, 타이머, 배달, 길 안내 소식을 PillBar에 보여 주려고 알림을 읽어요.\n\n" +
            "알림 내용은 휴대전화 안에서 PillBar를 그리는 데만 쓰고, 저장하거나 밖으로 보내지 않아요.\n\n" +
            "켜는 방법\n① 열린 화면에서 스위치 켜기\n② '허용' 누르기",
        "스위치를 켜고 '허용'을 눌러 주세요",
        "동의하고 켜기",
        false,
    ),
    STATUS_ICONS(
        "상태표시줄 알림 아이콘 끄기",
        "상태표시줄을 비워 주세요",
        "상태표시줄 왼쪽의 작은 알림 아이콘을 끄면 PillBar가 더 깔끔하게 보여요.\n\n" +
            "설정이 열리면 '알림 스타일'에서 '표시 안 함'을 골라 주세요.",
        "'알림 스타일'에서 '표시 안 함'을 골라 주세요",
        "설정 열기",
        true,
    ),
    POPUPS(
        "알림 팝업 끄기",
        "팝업 대신 PillBar로 받아요",
        "알림이 오면 위에서 내려오는 팝업이 PillBar를 가려요. 갤럭시는 팝업을 한 번에 끌 수 없어 앱마다 꺼야 해요.\n\n" +
            "설정이 열리면 카카오톡처럼 자주 쓰는 앱을 눌러 '알림 팝업' 체크를 풀어 주세요.",
        "자주 쓰는 앱을 눌러 '알림 팝업' 체크를 풀어 주세요",
        "설정 열기",
        true,
    );

    fun isDone(context: Context, prefs: Prefs) = when (this) {
        ACCESSIBILITY -> context.serviceEnabled("enabled_accessibility_services", IslandOverlayService::class.java)
        LISTENER -> context.serviceEnabled("enabled_notification_listeners", IslandNotificationService::class.java)
        STATUS_ICONS -> prefs.statusIconsOff
        POPUPS -> prefs.popupsOff
    }

    fun markDone(prefs: Prefs) {
        if (this == STATUS_ICONS) prefs.statusIconsOff = true
        if (this == POPUPS) prefs.popupsOff = true
    }

    fun open(context: Context) {
        // PillBar 스위치가 있는 화면으로 바로 간다. 기기가 막으면 목록 화면을 연다.
        val overlay = ComponentName(context, IslandOverlayService::class.java)
        val listener = ComponentName(context, IslandNotificationService::class.java)
        val intents = when (this) {
            ACCESSIBILITY -> listOf(
                Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                    .putExtra(Intent.EXTRA_COMPONENT_NAME, overlay.flattenToString()),
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).highlight(overlay),
            )
            LISTENER -> listOf(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString()),
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).highlight(listener),
            )
            else -> emptyList()
        } + when (this) {
            ACCESSIBILITY, LISTENER -> emptyList()
            // 삼성 화면이 없는 기기에서는 일반 알림 설정으로 대신 연다.
            STATUS_ICONS -> listOf("com.samsung.settings.STATUSBAR_NOTIFICATION_SETTINGS", NOTIFICATION_SETTINGS)
            POPUPS -> listOf("android.settings.ALL_APPS_NOTIFICATION_SETTINGS", NOTIFICATION_SETTINGS)
        }.map(::Intent) + Intent(Settings.ACTION_SETTINGS)
        for (intent in intents) {
            try {
                context.startActivity(intent)
                Toast.makeText(context, toast, Toast.LENGTH_LONG).show()
                return
            } catch (_: RuntimeException) { // 화면이 없거나(ActivityNotFound) 막혀 있으면(Security) 다음 화면
            }
        }
    }

    companion object {
        fun allDone(context: Context, prefs: Prefs) = entries.all { it.isDone(context, prefs) }
    }
}

private const val NOTIFICATION_SETTINGS = "android.settings.NOTIFICATION_SETTINGS"

/** 설정 목록에서 PillBar 항목을 찾아 강조하게 한다(지원하는 기기만). */
private fun Intent.highlight(component: ComponentName): Intent {
    val key = component.flattenToString()
    return putExtra(":settings:fragment_args_key", key)
        .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", key) })
}

fun Context.serviceEnabled(setting: String, service: Class<*>): Boolean =
    Settings.Secure.getString(contentResolver, setting).orEmpty().split(':')
        .any { ComponentName.unflattenFromString(it) == ComponentName(this, service) }
