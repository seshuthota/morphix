package com.morphix.core.kernel

/** Shows a phone notification for the `notify` action. */
interface UserNotifier {
    /** False when the user has turned the app's notifications off. */
    fun show(title: String, text: String?, videoId: String?): Boolean
}
