package com.annhonii.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Profile list. "default" keeps the original WebView data dir, so existing logins stay. */
object Profiles {
    const val DEFAULT = "default"

    class P(val id: String, val name: String)

    private fun sp(c: Context) = c.getSharedPreferences("bro_profiles", Context.MODE_PRIVATE)

    fun all(c: Context): List<P> {
        val out = ArrayList<P>()
        try {
            val a = JSONArray(sp(c).getString("list", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(P(o.getString("id"), o.getString("name")))
            }
        } catch (_: Exception) { }
        if (out.none { it.id == DEFAULT }) out.add(0, P(DEFAULT, "Profile 1"))
        return out
    }

    fun activeId(c: Context): String = sp(c).getString("active", DEFAULT) ?: DEFAULT

    fun active(c: Context): P = all(c).firstOrNull { it.id == activeId(c) } ?: all(c)[0]

    fun create(c: Context, name: String): P {
        val p = P("p" + java.lang.Long.toString(System.currentTimeMillis(), 36), name)
        val a = JSONArray()
        for (x in all(c) + p) a.put(JSONObject().put("id", x.id).put("name", x.name))
        sp(c).edit().putString("list", a.toString()).commit()
        return p
    }

    fun setActive(c: Context, id: String) {
        sp(c).edit().putString("active", id).commit()
    }
}
