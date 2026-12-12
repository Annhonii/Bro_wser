package com.annhonii.browser

const val START_URL = "about:home"

/** The built-in new-tab page, styled with the Material 3 design system. */
object StartPage {
    private fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)

    fun html(incognito: Boolean = false, engine: Engines.Engine = Engines.all[0]): String {
        val head = if (incognito) "You\u2019re Incognito" else "Bro_wser"
        val sub = if (incognito) "Cookies, logins and site data from this session are deleted when you close it."
        else "Fast. Light. Yours."
        return """<!doctype html><html><head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
html,body{margin:0;height:100%;background:${hex(Ds.surface)};color:${hex(Ds.onSurface)};font-family:-apple-system,'SF Pro Text',Roboto,sans-serif}
body{display:flex;flex-direction:column;align-items:center;justify-content:center;padding:0 24px;box-sizing:border-box}
h1{font-size:44px;font-weight:400;margin:0 0 28px;color:${hex(Ds.onSurface)};text-align:center}
form{width:100%;max-width:560px}
input{width:100%;box-sizing:border-box;border:0;outline:0;border-radius:28px;height:56px;padding:0 24px;font-size:16px;background:${hex(Ds.surfaceContainerHigh)};color:${hex(Ds.onSurface)}}
input::placeholder{color:${hex(Ds.onSurfaceVariant)}}
p{margin-top:24px;color:${hex(Ds.onSurfaceVariant)};font-size:14px;text-align:center;max-width:420px;line-height:1.45}
</style></head><body>
<h1>$head</h1>
<form action="${engine.search.substringBefore("?")}" method="get"><input name="${engine.search.substringAfter("?").substringBefore("=")}" type="search" placeholder="Search ${engine.name}" autocomplete="off"></form>
<p>$sub</p>
</body></html>"""
    }
}
