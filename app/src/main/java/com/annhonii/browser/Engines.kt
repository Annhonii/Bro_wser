package com.annhonii.browser

/** Search engines the address bar and the home page can use. */
object Engines {
    class Engine(val id: String, val name: String, val search: String, val color: Int, val letter: String)

    val all = listOf(
        Engine("google", "Google", "https://www.google.com/search?q=", 0xFF4285F4.toInt(), "G"),
        Engine("ddg", "DuckDuckGo", "https://duckduckgo.com/?q=", 0xFFDE5833.toInt(), "D"),
        Engine("bing", "Bing", "https://www.bing.com/search?q=", 0xFF008373.toInt(), "B"),
        Engine("brave", "Brave", "https://search.brave.com/search?q=", 0xFFFB542B.toInt(), "B"),
        Engine("ecosia", "Ecosia", "https://www.ecosia.org/search?q=", 0xFF36AC3F.toInt(), "E"),
        Engine("yahoo", "Yahoo", "https://search.yahoo.com/search?p=", 0xFF6001D2.toInt(), "Y"),
        Engine("startpage", "Startpage", "https://www.startpage.com/do/search?q=", 0xFF5B7DE8.toInt(), "S")
    )

    fun get(id: String?): Engine = all.firstOrNull { it.id == id } ?: all[0]
}
