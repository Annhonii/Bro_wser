package com.annhonii.browser

import android.graphics.Bitmap
import android.webkit.WebView

/** A named, coloured set of tabs (Chrome-style tab group). Empty groups disappear on their own. */
class TabGroup(val id: String, var name: String, var color: Int)

object GroupColors {
    val list = intArrayOf(
        0xFF1A73E8.toInt(), // blue
        0xFFD93025.toInt(), // red
        0xFFF9AB00.toInt(), // yellow
        0xFF1E8E3E.toInt(), // green
        0xFFD01884.toInt(), // pink
        0xFF9334E6.toInt(), // purple
        0xFF12B5CB.toInt(), // cyan
        0xFFE8710A.toInt(), // orange
        0xFF5F6368.toInt()  // grey
    )

    /** First colour no existing group uses, so new groups look different from each other. */
    fun next(used: List<Int>): Int = list.firstOrNull { it !in used } ?: list[used.size % list.size]
}

/** One browser tab. The WebView is created lazily and can be dropped under memory pressure. */
class Tab(var url: String?) {
    var web: WebView? = null
    var title: String = ""
    var thumb: Bitmap? = null
    var loading = false
    var prog = 0
    var lastUse = 0L

    /** Group this tab belongs to (null = ungrouped). Tabs of one group are kept next to each other. */
    var group: TabGroup? = null

    /** Name of the language this page was translated to (null = original). Reset on every navigation. */
    var translatedTo: String? = null
    var bridge: TranslateBridge? = null

    /** Video-looking URLs seen in this tab's network traffic (filled from a background thread). */
    val sniffed = java.util.concurrent.CopyOnWriteArrayList<String>()
}
