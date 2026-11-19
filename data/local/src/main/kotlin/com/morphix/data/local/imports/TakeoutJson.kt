package com.morphix.data.local.imports

import java.io.Reader
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The file did not look like a Takeout JSON history array. */
class TakeoutJsonException(message: String) : Exception(message)

/**
 * A streaming reader for the top-level array of a Takeout `watch-history.json` or
 * `search-history.json`. The file is 25 MB, so elements are handed over one at a time as text and
 * decoded on their own; nothing keeps the whole document in memory.
 */
internal object TakeoutJson {
    @Serializable
    internal data class Element(
        val header: String? = null,
        val title: String? = null,
        val titleUrl: String? = null,
        val subtitles: List<Subtitle>? = null,
        val time: String? = null,
    )

    @Serializable
    internal data class Subtitle(val name: String? = null, val url: String? = null)

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Every top-level element of the array in [source], one at a time; null for an element that
     * could not be decoded. The caller counts those and moves on.
     */
    fun forEachElement(source: Reader, onElement: (Element?) -> Unit) {
        val stream = CharStream(source)
        stream.skipWhitespace()
        if (stream.peek() != '['.code) {
            throw TakeoutJsonException("Expected a JSON array (watch history or search history)")
        }
        stream.read()
        while (true) {
            val text = stream.nextElement() ?: return
            if (text.isBlank()) continue
            val element = try {
                json.decodeFromString(Element.serializer(), text)
            } catch (_: Exception) {
                null
            }
            onElement(element)
        }
    }

    /** A buffered reader that yields one JSON value at a time from a top-level array. */
    private class CharStream(private val reader: Reader) {
        private val buffer = CharArray(BUFFER_CHARS)
        private var index = 0
        private var size = 0
        private var pushback = -1
        private var ended = false

        fun peek(): Int {
            if (pushback >= 0) return pushback
            if (index >= size) {
                size = reader.read(buffer)
                index = 0
                if (size <= 0) return -1
            }
            return buffer[index].code
        }

        fun read(): Int {
            if (pushback >= 0) {
                val char = pushback
                pushback = -1
                return char
            }
            if (index >= size) {
                size = reader.read(buffer)
                index = 0
                if (size <= 0) return -1
            }
            return buffer[index++].code
        }

        fun skipWhitespace() {
            while (true) {
                val char = peek()
                if (char < 0 || !isWhitespace(char)) return
                read()
            }
        }

        /**
         * The text of the next value, or null at the closing bracket. Objects and arrays are
         * returned whole, quotes and escapes untouched, so a nested comma cannot split a value.
         */
        fun nextElement(): String? {
            if (ended) return null
            skipWhitespace()
            var char = peek()
            if (char == ']'.code) {
                read()
                ended = true
                return null
            }
            if (char == ','.code) {
                read()
                skipWhitespace()
                char = peek()
            }
            if (char < 0) {
                ended = true
                return null
            }
            return if (char == '"'.code) string() else nestedOrScalar()
        }

        private fun string(): String {
            val out = StringBuilder()
            out.append(read().toChar())
            while (true) {
                val char = read()
                if (char < 0) throw TakeoutJsonException("The file ends inside a string")
                out.append(char.toChar())
                if (char == '\\'.code) {
                    val escaped = read()
                    if (escaped < 0) throw TakeoutJsonException("The file ends inside a string")
                    out.append(escaped.toChar())
                } else if (char == '"'.code) {
                    return out.toString()
                }
            }
        }

        private fun nestedOrScalar(): String {
            val out = StringBuilder()
            var char = peek()
            if (char == '{'.code || char == '['.code) {
                var depth = 0
                var inString = false
                var escaped = false
                while (true) {
                    val next = read()
                    if (next < 0) throw TakeoutJsonException("The file ends inside a value")
                    out.append(next.toChar())
                    if (inString) {
                        when {
                            escaped -> escaped = false
                            next == '\\'.code -> escaped = true
                            next == '"'.code -> inString = false
                        }
                    } else {
                        when (next.toChar()) {
                            '"' -> inString = true

                            '{', '[' -> depth++

                            '}', ']' -> {
                                depth--
                                if (depth == 0) return out.toString()
                            }
                        }
                    }
                }
            }
            while (true) {
                char = peek()
                if (char < 0 || char == ','.code || char == ']'.code) return out.toString()
                out.append(read().toChar())
            }
        }

        private fun isWhitespace(char: Int): Boolean = when (char.toChar()) {
            ' ', '\n', '\r', '\t', '\uFEFF' -> true
            else -> false
        }
    }

    private const val BUFFER_CHARS = 16 * 1024
}
