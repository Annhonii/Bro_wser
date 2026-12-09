package com.annhonii.browser

import android.graphics.Bitmap
import android.webkit.WebView

/** One browser tab. The WebView is created lazily and can be dropped under memory pressure. */
class Tab(var url: String?) {
    var web: WebView? = null
    var title: String = ""
    var thumb: Bitmap? = null
    var loading = false
    var prog = 0
    var lastUse = 0L

    /** Video-looking URLs seen in this tab's network traffic (filled from a background thread). */
    val sniffed = java.util.concurrent.CopyOnWriteArrayList<String>()
}
