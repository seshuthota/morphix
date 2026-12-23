package com.morphix.runtime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morphix.core.api.Row as DataRow
import com.morphix.core.designsystem.text.Formatters
import com.morphix.runtime.definition.DayBarsSpec
import com.morphix.runtime.definition.StatMeasure
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/** What a Stat shows. Rows of another kind than the measure needs give zero. */
internal object WatchTimeText {
    fun stat(rows: List<DataRow>, measure: StatMeasure): String {
        val days = rows.filterIsInstance<DataRow.Day>()
        return when (measure) {
            StatMeasure.Count -> (rows.size - days.count { !it.counts }).toString()
            StatMeasure.WatchTime -> Formatters.formatWatchTime(days.sumOf { it.playedMs })
            StatMeasure.Streak -> (days.lastOrNull()?.streak ?: 0).let { if (it == 1) "1 day" else "$it days" }
        }
    }
}

/** One bar: a day, or a month when there are too many days to tell apart. */
data class DayBar(val playedMs: Long, val label: String, val name: String)

internal object DayBars {
    /** More days than this are shown per month. */
    private const val MAX_DAYS = 62

    /** Every weekday is named up to this many bars; above it every fifth bar has its date. */
    private const val MAX_WEEKDAYS = 7
    private const val DATE_EVERY = 5

    fun of(rows: List<DataRow>, locale: Locale = Locale.getDefault()): List<DayBar> {
        val days = rows.filterIsInstance<DataRow.Day>().sortedBy { it.day }
        if (days.size > MAX_DAYS) {
            return days.groupBy { YearMonth.from(LocalDate.ofEpochDay(it.day)) }.map { (month, group) ->
                DayBar(
                    playedMs = group.sumOf { it.playedMs },
                    label = month.month.getDisplayName(TextStyle.NARROW, locale),
                    name = month.month.getDisplayName(TextStyle.FULL, locale),
                )
            }
        }
        return days.mapIndexed { index, row ->
            val date = LocalDate.ofEpochDay(row.day)
            val weekday = date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
            val label = when {
                days.size <= MAX_WEEKDAYS -> weekday
                (days.lastIndex - index) % DATE_EVERY == 0 -> date.dayOfMonth.toString()
                else -> ""
            }
            DayBar(row.playedMs, label, "$weekday ${date.dayOfMonth} ${date.month.getDisplayName(TextStyle.SHORT, locale)}")
        }
    }
}

private val BarsHeight = 96.dp

/** Bars from one baseline. The longest one carries its time, which gives the others their scale. */
@Composable
internal fun RenderedDayBars(nodeId: String, bars: List<DayBar>, spec: DayBarsSpec) {
    if (bars.isEmpty()) return
    val longest = bars.maxOf { it.playedMs }.coerceAtLeast(1L)
    val top = bars.indexOfFirst { it.playedMs == longest }
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp).testTag("daybars:$nodeId")) {
        if (spec.label.isNotBlank()) {
            Text(
                spec.label,
                Modifier.padding(bottom = 4.dp),
                MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (top >= 0) {
            Text(
                "Most: ${Formatters.formatWatchTime(longest)}, ${bars[top].name}",
                Modifier.padding(bottom = 8.dp),
                MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        val gap = if (bars.size <= 14) 8.dp else 2.dp
        Row(
            Modifier.fillMaxWidth().height(BarsHeight),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.Bottom,
        ) {
            bars.forEach { bar ->
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .clearAndSetSemantics { contentDescription = "${bar.name}: ${Formatters.formatWatchTime(bar.playedMs)}" },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    // A day without play keeps a thin line, so it reads as zero and not as missing.
                    val shape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)
                    if (bar.playedMs > 0L) {
                        val share = (bar.playedMs.toFloat() / longest).coerceAtLeast(MIN_SHARE)
                        Box(Modifier.fillMaxWidth().fillMaxHeight(share).background(MaterialTheme.colorScheme.primary, shape))
                    } else {
                        Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
            bars.forEach { bar ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        bar.label,
                        Modifier.clearAndSetSemantics {},
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Visible,
                    )
                }
            }
        }
    }
}

/** The smallest share of the height a bar with any play gets, so it can be seen. */
private const val MIN_SHARE = 0.03f
