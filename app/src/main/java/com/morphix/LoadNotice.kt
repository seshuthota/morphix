package com.morphix

import com.morphix.runtime.definition.DefinitionErrorCodes
import com.morphix.runtime.engine.LoadReport
import java.text.DateFormat
import java.util.Date

/**
 * What to tell the user when their latest saved layout could not be loaded at launch, or null when
 * it loaded (or was upgraded) normally. Without this the fallback happens silently and the user
 * only sees their tabs change.
 */
fun loadNotice(
    report: LoadReport?,
    formatTime: (Long) -> String = { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) },
): String? {
    val newer = when (report) {
        is LoadReport.FellBack -> report.errors
        is LoadReport.BuiltInDefault -> report.errors
        else -> return null
    }.any { it.code == DefinitionErrorCodes.SCHEMA_TOO_NEW }
    val why = if (newer) "was saved by a newer version of Morphix" else "couldn't be loaded"
    return when (report) {
        is LoadReport.FellBack ->
            if (report.restoredAt > 0) {
                "Your latest layout $why. Restored the one from ${formatTime(report.restoredAt)}."
            } else {
                "Your latest layout $why. Restored an earlier one."
            }

        else -> "Your saved layout $why. Started from the default; your theme and speed are kept."
    }
}
