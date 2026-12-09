package com.annhonii.browser

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Process

/** Runs in its own process: kills the browser process, then relaunches it with the new profile. */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val next = intent.getParcelableExtra<Intent>("next")
        val pid = intent.getIntExtra("pid", -1)
        if (pid > 0) Process.killProcess(pid)
        if (next != null) startActivity(next)
        finish()
        Runtime.getRuntime().exit(0)
    }
}
