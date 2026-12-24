package com.morphix.agent

/** What a button on a lesson asks the Assistant, in words the user could have typed. */
object PathRequests {
    fun easierLesson(lesson: String, path: String): String =
        "I didn't get the lesson \"$lesson\" in my learning path \"$path\". Find an easier video that teaches the same thing and " +
            "put it right after that lesson. Leave the rest of the path as it is."
}
