package com.topstatusisland.app

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    val raw: SharedPreferences = context.getSharedPreferences("island", Context.MODE_PRIVATE)

    /** 자동으로 찾은 카메라 위치에서의 세로 보정(dp) */
    var offsetY: Int
        get() = raw.getInt("offsetY", 0)
        set(v) = raw.edit().putInt("offsetY", v).apply()

    /** 알약 두께 보정(dp). 예전 값(두께 6이 기본이 되기 전)은 새 키로 옮기지 않는다. */
    var extraHeight: Int
        get() = raw.getInt(KEY_EXTRA_HEIGHT, 0)
        set(v) = raw.edit().putInt(KEY_EXTRA_HEIGHT, v).apply()

    /** 접힌 알약의 가로 길이 보정(dp) */
    var extraWidth: Int
        get() = raw.getInt(KEY_EXTRA_WIDTH, 0)
        set(v) = raw.edit().putInt(KEY_EXTRA_WIDTH, v).apply()

    /** 띄울 내용이 없을 때도 작은 알약을 남겨둘지 */
    var alwaysShow: Boolean
        get() = raw.getBoolean("alwaysShow", false)
        set(v) = raw.edit().putBoolean("alwaysShow", v).apply()

    /** 시작 설정에서 사용자가 직접 바꿨다고 답한 시스템 설정. 앱이 읽을 수 없어 답을 기억한다. */
    var statusIconsOff: Boolean
        get() = raw.getBoolean("statusIconsOff", false)
        set(v) = raw.edit().putBoolean("statusIconsOff", v).apply()

    var popupsOff: Boolean
        get() = raw.getBoolean("popupsOff", false)
        set(v) = raw.edit().putBoolean("popupsOff", v).apply()

    /** 시작 설정의 소개 화면을 본 적이 있는지 */
    var setupSeen: Boolean
        get() = raw.getBoolean("setupSeen", false)
        set(v) = raw.edit().putBoolean("setupSeen", v).apply()
}

private const val KEY_EXTRA_HEIGHT = "extraHeight2"
private const val KEY_EXTRA_WIDTH = "extraWidth2"
