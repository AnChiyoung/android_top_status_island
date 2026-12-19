package com.topstatusisland.app

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    val raw: SharedPreferences = context.getSharedPreferences("island", Context.MODE_PRIVATE)

    /** 자동으로 찾은 카메라 위치에서의 세로 보정(dp) */
    var offsetY: Int
        get() = raw.getInt("offsetY", 0)
        set(v) = raw.edit().putInt("offsetY", v).apply()

    /** 알약 두께 보정(dp) */
    var extraHeight: Int
        get() = raw.getInt("extraHeight", 0)
        set(v) = raw.edit().putInt("extraHeight", v).apply()

    /** 접힌 알약의 가로 길이 보정(dp) */
    var extraWidth: Int
        get() = raw.getInt("extraWidth", 0)
        set(v) = raw.edit().putInt("extraWidth", v).apply()

    /** 띄울 내용이 없을 때도 작은 알약을 남겨둘지 */
    var alwaysShow: Boolean
        get() = raw.getBoolean("alwaysShow", false)
        set(v) = raw.edit().putBoolean("alwaysShow", v).apply()
}
