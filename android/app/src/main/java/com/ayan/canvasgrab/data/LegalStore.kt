package com.ayan.canvasgrab.data

import android.content.Context

/**
 * 首次启动的合规声明是否已被接受。
 *
 * 用带版本号的 key：措辞大改时把 key 升到 accepted_v2，老用户会再看一遍。
 * 放在 SharedPreferences 里而不是文件，是因为它只有一比特信息，读写都发生在主线程。
 */
object LegalStore {

    private const val PREFS = "legal"
    private const val KEY = "accepted_v1"

    fun accepted(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun accept(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, true)
            .apply()
    }
}
