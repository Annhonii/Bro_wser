package com.annhonii.browser

import android.app.Application
import android.os.Build
import android.webkit.WebView

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Each profile = its own WebView data directory (cookies, storage, cache fully separate).
        // Must run before any WebView is created in this process.
        if (Build.VERSION.SDK_INT >= 28) {
            val id = Profiles.activeId(this)
            if (id != Profiles.DEFAULT) {
                try { WebView.setDataDirectorySuffix(id) } catch (_: Exception) { }
            }
        }
    }
}
