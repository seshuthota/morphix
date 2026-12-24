package com.morphix.core.model

/**
 * Small pictures of a video at even steps, laid out in rows on a few larger images ("sheets"), for
 * showing what is at a position before seeking there.
 */
data class SeekPreviews(
    val sheetUrls: List<String>,
    val columns: Int,
    val rows: Int,
    val frameWidth: Int,
    val frameHeight: Int,
    val frameCount: Int,
    val frameDurationMs: Long,
) {
    /** One picture: which sheet it is on and where. */
    data class Frame(val sheetUrl: String, val column: Int, val row: Int)

    val aspectRatio: Float get() = frameWidth.toFloat() / frameHeight

    fun frameAt(positionMs: Long): Frame {
        val index = (positionMs.coerceAtLeast(0) / frameDurationMs).coerceAtMost(frameCount - 1L).toInt()
        val perSheet = columns * rows
        val sheet = (index / perSheet).coerceAtMost(sheetUrls.lastIndex)
        val onSheet = (index - sheet * perSheet).coerceAtMost(perSheet - 1)
        return Frame(sheetUrls[sheet], column = onSheet % columns, row = onSheet / columns)
    }

    companion object {
        /** The sharpest usable set no wider than [maxWidth]; null when there is none. */
        fun pick(sets: List<SeekPreviews>, maxWidth: Int = 320): SeekPreviews? = sets
            .filter {
                it.sheetUrls.isNotEmpty() && it.columns > 0 && it.rows > 0 && it.frameWidth > 0 &&
                    it.frameHeight > 0 && it.frameCount > 0 && it.frameDurationMs > 0
            }
            .let { usable ->
                usable.filter { it.frameWidth <= maxWidth }.maxByOrNull { it.frameWidth }
                    ?: usable.minByOrNull { it.frameWidth }
            }
    }
}
