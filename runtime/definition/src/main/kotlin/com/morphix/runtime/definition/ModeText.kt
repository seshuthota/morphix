package com.morphix.runtime.definition

/** Plain words for a mode, shared by Settings and the change card. */
object ModeText {
    /** "23:00 to 06:00, Mon Tue, on mobile data" */
    fun moment(moment: Moment): String = listOfNotNull(
        if (moment.from != null && moment.to != null) "${moment.from} to ${moment.to}" else null,
        moment.days.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(" ") { it.name },
        when (moment.network) {
            NetworkKind.Wifi -> "on Wi-Fi"
            NetworkKind.Mobile -> "on mobile data"
            null -> null
        },
        when (moment.screen) {
            ScreenPower.On -> "screen on"
            ScreenPower.Off -> "screen off"
            null -> null
        }
    ).joinToString()

    fun changes(mode: Mode): String = listOfNotNull(
        mode.theme.takeIf { it.isNotEmpty() }?.entries?.joinToString(prefix = "theme ") { "${it.key} ${it.value.toString().trim('"')}" },
        mode.show.takeIf { it.isNotEmpty() }?.joinToString(prefix = "shows ", postfix = " (only then)"),
        mode.hide.takeIf { it.isNotEmpty() }?.joinToString(prefix = "hides "),
        mode.settings.autoplayNext?.let { if (it) "autoplay on" else "autoplay off" }
    ).joinToString("; ")
}
