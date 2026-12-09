package com.annhonii.browser

const val START_URL = "about:home"

/** The built-in new-tab page, coloured with the current Material You palette. */
object StartPage {
    private fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)

    fun html(incognito: Boolean = false): String {
        val head = if (incognito) "You\u2019re Incognito" else "Bro_wser"
        val sub = if (incognito) "Cookies, logins and site data from this session are deleted when you close it."
        else "Fast. Light. Yours."
        return """<!doctype html><html><head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
html,body{margin:0;height:100%;background:${hex(M3.surface)};color:${hex(M3.onSurface)};font-family:sans-serif}
body{display:flex;flex-direction:column;align-items:center;justify-content:center;padding:0 24px;box-sizing:border-box}
h1{font-size:36px;font-weight:600;margin:0 0 28px;letter-spacing:-.5px;color:${hex(M3.primary)};text-align:center}
form{width:100%;max-width:560px}
input{width:100%;box-sizing:border-box;border:0;outline:0;border-radius:28px;padding:17px 24px;font-size:17px;background:${hex(M3.surfaceHigh)};color:${hex(M3.onSurface)}}
input::placeholder{color:${hex(M3.onSurfaceVariant)}}
p{margin-top:22px;color:${hex(M3.onSurfaceVariant)};font-size:14px;text-align:center;max-width:420px;line-height:1.45}
</style></head><body>
<h1>$head</h1>
<form action="https://www.google.com/search" method="get"><input name="q" type="search" placeholder="Search Google" autocomplete="off"></form>
<p>$sub</p>
</body></html>"""
    }
}
