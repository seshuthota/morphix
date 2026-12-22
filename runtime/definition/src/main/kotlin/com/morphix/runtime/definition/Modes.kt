package com.morphix.runtime.definition

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class Weekday(val day: DayOfWeek) {
    @SerialName("mon")
    Mon(DayOfWeek.MONDAY),

    @SerialName("tue")
    Tue(DayOfWeek.TUESDAY),

    @SerialName("wed")
    Wed(DayOfWeek.WEDNESDAY),

    @SerialName("thu")
    Thu(DayOfWeek.THURSDAY),

    @SerialName("fri")
    Fri(DayOfWeek.FRIDAY),

    @SerialName("sat")
    Sat(DayOfWeek.SATURDAY),

    @SerialName("sun")
    Sun(DayOfWeek.SUNDAY)
}

@Serializable
enum class NetworkKind {
    @SerialName("wifi")
    Wifi,

    @SerialName("mobile")
    Mobile
}

@Serializable
enum class ScreenPower {
    @SerialName("on")
    On,

    @SerialName("off")
    Off
}

/** What a [Moment] is checked against: the phone's local time and its state. Null is unknown. */
data class MomentContext(val time: LocalDateTime, val network: NetworkKind? = null, val screen: ScreenPower? = null)

/**
 * A stretch of time or a state of the phone. Every field given must hold; an unknown state does
 * not. [from] and [to] ("HH:mm") come together and may cross midnight, and such a stretch belongs
 * to the day it started on.
 */
@Serializable
data class Moment(
    val from: String? = null,
    val to: String? = null,
    val days: List<Weekday> = emptyList(),
    val network: NetworkKind? = null,
    val screen: ScreenPower? = null
) {
    val isEmpty: Boolean get() = this == Moment()

    /** What is wrong with it, each with a hint. */
    fun problems(): List<Pair<String, String>> = buildList {
        if (isEmpty) add("\"when\" is empty." to "Say when it holds: from and to, days, network or screen.")
        if ((from == null) != (to == null)) add("from and to come together." to "Give both, such as 23:00 and 06:00.")
        listOfNotNull(from, to).filter { parseTime(it) == null }.forEach {
            add("'$it' is not a time." to "Use 24-hour HH:mm, such as 06:30 or 23:00.")
        }
        if (from != null && from == to) {
            add("from and to are the same time." to "Leave both out for the whole day and use days.")
        }
    }

    fun holds(context: MomentContext): Boolean = holdsAt(context.time) &&
        (network == null || network == context.network) &&
        (screen == null || screen == context.screen)

    /** When its hours or days next begin after [time]; null when only the phone's state counts. */
    fun nextStart(time: LocalDateTime): LocalDateTime? {
        if (from == null && days.isEmpty()) return null
        val start = from?.let(::parseTime) ?: LocalTime.MIDNIGHT
        return (0L..DAYS_IN_WEEK).map { time.toLocalDate().plusDays(it).atTime(start) }
            .firstOrNull { it > time && onDay(it.dayOfWeek) }
    }

    fun holdsAt(time: LocalDateTime): Boolean {
        val start = from?.let(::parseTime)
        val end = to?.let(::parseTime)
        if (start == null || end == null) return from == null && to == null && onDay(time.dayOfWeek)
        val now = time.toLocalTime()
        return if (start < end) {
            now >= start && now < end && onDay(time.dayOfWeek)
        } else {
            (now >= start && onDay(time.dayOfWeek)) || (now < end && onDay(time.dayOfWeek.minus(1)))
        }
    }

    private fun onDay(day: DayOfWeek) = days.isEmpty() || days.any { it.day == day }

    companion object {
        private const val DAYS_IN_WEEK = 7L
        private val TIME = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

        fun parseTime(text: String): LocalTime? = text.takeIf(TIME::matches)?.let(LocalTime::parse)
    }
}

/** The settings a mode may override while it holds. */
@Serializable
data class ModeSettings(val autoplayNext: Boolean? = null)

/**
 * While [moment] holds, parts of the app are different. A mode is laid over the definition and never
 * written into it, so nothing has to be put back when it ends, even if the app was closed then.
 */
@Serializable
data class Mode(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    @SerialName("when")
    val moment: Moment,
    /** Theme fields to change, as in `set_theme`. */
    val theme: JsonObject = JsonObject(emptyMap()),
    /** Ids of sections or components that are on screen only while a mode showing them holds. */
    val show: List<String> = emptyList(),
    /** Ids of sections or components to leave out while it holds. */
    val hide: List<String> = emptyList(),
    val settings: ModeSettings = ModeSettings()
) {
    val changesNothing: Boolean
        get() = theme.isEmpty() && show.isEmpty() && hide.isEmpty() && settings == ModeSettings()
}

/** The modes that hold, in definition order: where two disagree, the later one wins. */
fun Experience.activeModes(context: MomentContext): List<Mode> = modes.filter { it.enabled && it.moment.holds(context) }

/** The theme with the active modes' fields over it. Fields that do not decode are ignored. */
fun Experience.themeIn(active: List<Mode>): ThemeSpec = active.fold(theme) { theme, mode -> theme.withFields(mode.theme) ?: theme }

internal fun ThemeSpec.withFields(fields: JsonObject): ThemeSpec? {
    if (fields.isEmpty()) return this
    val base = DefinitionJson.encodeToJsonElement(ThemeSpec.serializer(), this) as JsonObject
    return runCatching { DefinitionJson.decodeFromJsonElement(ThemeSpec.serializer(), JsonObject(base + fields)) }.getOrNull()
}

fun Experience.autoplayIn(active: List<Mode>): Boolean? = active.mapNotNull { it.settings.autoplayNext }.lastOrNull()

/** This definition with the screens as they look while [active] holds. */
fun Experience.withSections(active: List<Mode>): Experience {
    if (modes.isEmpty()) return this
    // Also for a mode that is switched off: what only it shows does not appear all day instead.
    val hidden = modes.flatMap { it.show }.toMutableSet()
    active.forEach {
        hidden -= it.show.toSet()
        hidden += it.hide
    }
    if (hidden.isEmpty()) return this
    return copy(screens = screens.map { it.copy(root = it.root.without(hidden)) })
}

private fun Node.without(ids: Set<String>): Node = when (this) {
    is Node.Component -> this
    is Node.Container -> copy(children = children.filter { it.id !in ids }.map { it.without(ids) })
}
