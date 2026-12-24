package com.morphix.core.api

import com.morphix.core.model.VideoSearchOptions

/**
 * The params of the `topic` source: what a feed about one subject is made from. Params are plain
 * strings, so the lists are written with "|" between their entries.
 */
object TopicParams {
    /** Search phrases, each one naming the subject. */
    const val SEARCHES = "searches"

    /** Channel ids, URLs or names, followed or not. */
    const val CHANNELS = "channels"

    /** How recent the videos should be; older ones only fill in when there are too few. */
    const val UPLOADED = VideoSearchOptions.UPLOADED

    const val MAX_SEARCHES = 5
    const val MAX_CHANNELS = 10
    val DEFAULT_UPLOADED = VideoSearchOptions.Uploaded.Month

    /** For a For you rule: there the subject matters most, and the ranking already favours what is new. */
    fun forRule(params: Map<String, String>): Map<String, String> = mapOf(UPLOADED to VideoSearchOptions.Uploaded.Year.id) + params

    fun list(value: String?): List<String> = value.orEmpty().split('|').map(String::trim).filter(String::isNotEmpty).distinct()

    fun joined(entries: List<String>): String = entries.joinToString("|")

    /** What is wrong, each with the param and a hint. */
    fun problems(params: Map<String, String>): List<Triple<String, String, String>> = buildList {
        val searches = list(params[SEARCHES])
        val channels = list(params[CHANNELS])
        if (searches.isEmpty() && channels.isEmpty()) {
            add(
                Triple(SEARCHES, "A topic needs searches or channels.", "For example \"searches\":\"rust programming|rust language news\".")
            )
        }
        if (searches.size > MAX_SEARCHES) {
            add(Triple(SEARCHES, "${searches.size} searches; the limit is $MAX_SEARCHES.", "Keep the ones that differ most."))
        }
        if (channels.size > MAX_CHANNELS) {
            add(Triple(CHANNELS, "${channels.size} channels; the limit is $MAX_CHANNELS.", "Keep the best ones."))
        }
        val allowed = VideoSearchOptions.params.getValue(UPLOADED)
        val uploaded = params[UPLOADED]
        if (uploaded != null && uploaded !in allowed) {
            add(Triple(UPLOADED, "Unknown age '$uploaded'.", "Use ${allowed.joinToString()}."))
        }
    }
}
