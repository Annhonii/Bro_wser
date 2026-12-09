package com.annhonii.browser

/** The browser UI running in the ":incognito" process: nothing is saved and all data is wiped on close. */
class IncognitoActivity : MainActivity() {
    override val incognito: Boolean get() = true
}
