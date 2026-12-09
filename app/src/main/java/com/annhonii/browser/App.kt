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
            if (Incognito.inProcess()) {
                // Incognito process: own empty data dir, wiped of anything an earlier session left behind.
                Incognito.wipeFiles(this)
                try { WebView.setDataDirectorySuffix(Incognito.SUFFIX) } catch (_: Exception) { }
                return
            }
            val id = Profiles.activeId(this)
            if (id != Profiles.DEFAULT) {
                try { WebView.setDataDirectorySuffix(id) } catch (_: Exception) { }
            }
        }
    }
}
