package com.faznet.tv.ui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration

/** A group of the home screen's side list (or a category of the library). */
data class GroupItem(val key: String, val title: String, val count: Int)

fun Context.isTv(): Boolean =
    (getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature("android.software.leanback")

/** A place in a film: 12:34, or 1:02:03. */
fun playTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
