package com.morphix.agent

/** What the Assistant may learn about what is said in a video. */
interface VideoReader {
    /** The video in the player, playing or paused; null when there is none. */
    fun playing(): PlayingVideo?

    /** The video's words from its captions, or null when the video cannot be opened. */
    suspend fun read(videoId: String): SpokenVideo?
}

data class PlayingVideo(val id: String, val positionMs: Long, val title: String? = null)

/** [lines] is empty when the video has no captions; the rest still says something about it. */
data class SpokenVideo(
    val id: String,
    val title: String,
    val channel: String? = null,
    val durationSec: Long? = null,
    val description: String = "",
    val chapters: List<Line> = emptyList(),
    val language: String? = null,
    val lines: List<Line> = emptyList(),
) {
    /** A chapter's title, or what is said, from [startMs] on. */
    data class Line(val startMs: Long, val text: String)
}

/** The video a reply is about: times it names up to [durationSec] open the video there. */
data class TimedVideo(val id: String, val durationSec: Long)

/**
 * A video's words as text for the model: blocks of a few sentences, each led by its time, so an
 * answer can say when. An hour of talk fits whole. A longer video is thinned evenly, which is enough
 * to say what it is about, and [render] gives any stretch, or the places some words come up, in full.
 */
internal object VideoWords {
    /** About 14k tokens, an hour of quick speech; fits the roomy context beside everything else. */
    const val MAX_CHARS = 55_000
    private const val BLOCK_CHARS = 220
    private const val BLOCK_MS = 40_000L
    private const val RUN = 8
    private const val AROUND = 2
    private const val GAP = "[…]"
    private val WORD = Regex("""[\p{L}\p{N}]+""")

    data class Block(val startMs: Long, val text: String) {
        override fun toString() = "[${clock(startMs)}] $text"
    }

    enum class Shape { Whole, Thinned, Found }

    data class Words(val text: String, val shape: Shape)

    fun clock(ms: Long): String {
        val total = ms.coerceAtLeast(0) / 1_000
        val minutes = total % 3_600 / 60
        val seconds = "%02d".format(java.util.Locale.ROOT, total % 60)
        return if (total >= 3_600) {
            "${total / 3_600}:${"%02d".format(java.util.Locale.ROOT, minutes)}:$seconds"
        } else {
            "$minutes:$seconds"
        }
    }

    fun blocks(lines: List<SpokenVideo.Line>): List<Block> {
        val blocks = mutableListOf<Block>()
        var start = 0L
        val text = StringBuilder()
        fun close() {
            if (text.isNotEmpty()) blocks += Block(start, text.toString())
            text.clear()
        }
        lines.forEach { line ->
            val words = line.text.trim()
            if (words.isEmpty()) return@forEach
            if (text.length >= BLOCK_CHARS || line.startMs - start >= BLOCK_MS) close()
            if (text.isEmpty()) start = line.startMs else text.append(' ')
            text.append(words)
        }
        close()
        return blocks
    }

    /** The words between [fromMs] and [toMs]. When they are too many: around [find], or thinned. */
    fun render(
        lines: List<SpokenVideo.Line>,
        fromMs: Long? = null,
        toMs: Long? = null,
        find: String? = null,
        max: Int = MAX_CHARS,
    ): Words {
        val blocks = blocks(lines).filter { toMs == null || it.startMs <= toMs }.let { all ->
            // The block that [fromMs] falls in began before it.
            if (fromMs == null) all else all.drop(all.indexOfLast { it.startMs <= fromMs }.coerceAtLeast(0))
        }
        val size = blocks.sumOf { it.toString().length + 1 }
        if (size <= max) return Words(blocks.joinToString("\n"), Shape.Whole)
        find?.let { found(blocks, it, max) }?.let { return Words(it, Shape.Found) }
        // Runs rather than single blocks: a few sentences together still make sense.
        val run = maxOf(RUN, size / max + 1)
        val keep = (run.toLong() * max / size).toInt().coerceAtLeast(1)
        return Words(join(blocks, blocks.indices.filter { it % run < keep }, max), Shape.Thinned)
    }

    /** The blocks with most of the words of [find], each with a little around it; null when there are none. */
    private fun found(blocks: List<Block>, find: String, max: Int): String? {
        val wanted = words(find).filter { it.length > 2 }.toSet().ifEmpty { words(find).toSet() }
        if (wanted.isEmpty()) return null
        val hits = blocks.indices.map { index ->
            // A thought runs over the end of a block, so the next one counts with it.
            val near = words(blocks[index].text + " " + blocks.getOrNull(index + 1)?.text.orEmpty())
            index to wanted.count { word -> near.any { it.startsWith(word) || (it.length > 3 && word.startsWith(it)) } }
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        if (hits.isEmpty()) return null
        val picked = sortedSetOf<Int>()
        var used = 0
        for ((index, _) in hits) {
            val added = (index - AROUND..index + AROUND + 1).filter { it in blocks.indices && it !in picked }
            val cost = added.sumOf { blocks[it].toString().length + 1 }
            if (used + cost > max / 2) break
            picked += added
            used += cost
        }
        return join(blocks, picked.toList(), max)
    }

    private fun words(text: String): List<String> = WORD.findAll(text.lowercase()).map { it.value }.toList()

    private fun join(blocks: List<Block>, picked: List<Int>, max: Int): String = buildString {
        picked.forEachIndexed { at, index ->
            if (index > (picked.getOrNull(at - 1) ?: -1) + 1) appendLine(GAP)
            appendLine(blocks[index])
        }
    }.trimEnd().take(max + max / 10)
}
