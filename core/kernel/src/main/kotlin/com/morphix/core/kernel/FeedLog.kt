package com.morphix.core.kernel

/** "For you" build and refresh steps in logcat (tag MorphixFeed); silent in JVM unit tests. */
internal object FeedLog {
    fun d(message: String) {
        runCatching { android.util.Log.d("MorphixFeed", message) }
    }
}
