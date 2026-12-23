package com.morphix.core.model

/** How a title is written, apart from what it says. */
object TitleStyle {
    private val WORD = Regex("\\p{L}+")

    /**
     * True for a title that shouts: at least two words of four letters or more are all capitals, and
     * they are at least half of such words. Short words do not count, so "NASA and ESA on the ISS"
     * is an ordinary title. Scripts without capitals never match.
     */
    fun isAllCaps(title: String): Boolean {
        val words = WORD.findAll(title).map { it.value }.filter { it.length >= MIN_LETTERS }.toList()
        val shouted = words.count { word -> word.all { it.isUpperCase() } }
        return shouted >= 2 && shouted * 2 >= words.size
    }

    private const val MIN_LETTERS = 4
}
