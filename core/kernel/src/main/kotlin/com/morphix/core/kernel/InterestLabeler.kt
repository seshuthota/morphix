package com.morphix.core.kernel

/** What a labeller sees about one watched video. No ids or history beyond this leave the device. */
data class LabelInput(
    val videoId: String,
    val title: String,
    val channel: String?,
    val category: String?,
    val tags: List<String>,
)

/**
 * Names the topic of watched videos ("Rust web development", "Indian cooking") so "For you" can
 * balance and show interests by topic. The app backs it with the Assistant's language model;
 * [None] is used when no model is configured or the user turned it off.
 */
fun interface InterestLabeler {
    /**
     * A short topic name per video id. [known] are topic names already in use; the labeller should
     * reuse one when it fits so the same interest keeps the same name. Videos it cannot label are
     * left out of the result.
     */
    suspend fun label(videos: List<LabelInput>, known: List<String>): Map<String, String>

    companion object {
        val None = InterestLabeler { _, _ -> emptyMap() }
    }
}
