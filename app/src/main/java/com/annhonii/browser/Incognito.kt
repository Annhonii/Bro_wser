package com.annhonii.browser

import android.app.Application
import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebViewDatabase
import java.io.File

/**
 * Incognito = a second process (":incognito") with its OWN WebView data directory.
 * Cookies, logins, storage and cache of normal browsing are therefore invisible in there, and
 * everything the incognito WebView writes is deleted when the session ends.
 * Needs Android 9+ (WebView.setDataDirectorySuffix).
 */
object Incognito {
    const val SUFFIX = "incognito"

    val supported: Boolean get() = Build.VERSION.SDK_INT >= 28

    /** True inside the ":incognito" process. */
    fun inProcess(): Boolean =
        Build.VERSION.SDK_INT >= 28 && (Application.getProcessName() ?: "").endsWith(":incognito")

    /** Deletes everything the incognito WebView wrote to disk. Run before it starts and after it is gone. */
    fun wipeFiles(c: Context) {
        try {
            File(c.applicationInfo.dataDir).listFiles()?.forEach {
                if (it.name.startsWith("app_webview_$SUFFIX")) it.deleteRecursively()
            }
            c.cacheDir.listFiles()?.forEach {
                if (it.name.contains(SUFFIX, true)) it.deleteRecursively()
            }
            File(c.cacheDir, "WebView").listFiles()?.forEach {
                if (it.name.contains(SUFFIX, true)) it.deleteRecursively()
            }
        } catch (_: Exception) { }
    }

    /** Clears the running incognito WebView's cookies, storage, saved logins and form data. */
    @Suppress("DEPRECATION")
    fun wipeLive(c: Context) {
        try {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        } catch (_: Exception) { }
        try { WebStorage.getInstance().deleteAllData() } catch (_: Exception) { }
        try {
            val db = WebViewDatabase.getInstance(c)
            db.clearHttpAuthUsernamePassword()
            db.clearFormData()
        } catch (_: Exception) { }
    }
}
