package com.morphix.core.model

import java.lang.Character.UnicodeScript

/** Finds a word or phrase in a title as people mean it: "AI" is in "New AI tools", not in "Explained". */
object TitleWords {
    /** Written without spaces between words (or, in Korean, with endings attached), so any place may be a word. */
    private val UNSPACED = setOf(
        UnicodeScript.HAN,
        UnicodeScript.HIRAGANA,
        UnicodeScript.KATAKANA,
        UnicodeScript.HANGUL,
        UnicodeScript.THAI,
        UnicodeScript.LAO,
        UnicodeScript.KHMER,
        UnicodeScript.MYANMAR,
    )
    private val MARKS = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK).map { it.toInt() }

    /** Whether [term] is in [text] as a whole word or phrase, in any case, with or without a plural s. */
    fun mentions(text: String, term: String): Boolean {
        val wanted = term.trim()
        if (wanted.isEmpty()) return false
        val opensWord = joins(wanted.codePointAt(0))
        val closesWord = joins(wanted.codePointBefore(wanted.length))
        var at = text.indexOf(wanted, ignoreCase = true)
        while (at >= 0) {
            val end = at + wanted.length
            val opens = !opensWord || at == 0 || !joins(text.codePointBefore(at))
            if (opens &&
                (!closesWord || endsAt(text, end) || (text.getOrNull(end)?.lowercaseChar() == 's' && endsAt(text, end + 1)))
            ) {
                return true
            }
            at = text.indexOf(wanted, at + 1, ignoreCase = true)
        }
        return false
    }

    fun mentionsAny(text: String, terms: Collection<String>): Boolean = terms.any { mentions(text, it) }

    private fun endsAt(text: String, end: Int) = end >= text.length || !joins(text.codePointAt(end))

    /** Whether a character makes one word with the letters beside it. */
    private fun joins(char: Int): Boolean =
        (Character.isLetterOrDigit(char) || Character.getType(char) in MARKS) && UnicodeScript.of(char) !in UNSPACED
}
