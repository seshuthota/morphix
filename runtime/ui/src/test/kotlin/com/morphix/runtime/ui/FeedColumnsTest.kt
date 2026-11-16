package com.morphix.runtime.ui

import com.morphix.runtime.definition.VideoListSpec
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedColumnsTest {

    private fun item(vararg props: Pair<String, Any>): GridItem.Video {
        val node = list("feed", *props)
        return GridItem.Video(node.id, video("a"), VideoListSpec.of(node), span = GRID_TRACKS)
    }

    @Test
    fun columnsFollowWidth() {
        assertEquals(1, feedColumnsFor(411))
        assertEquals(2, feedColumnsFor(700))
        assertEquals(3, feedColumnsFor(915))
    }

    @Test
    fun onlyFullWidthFeedListsSplit() {
        assertEquals(GRID_TRACKS / 2, item("cardStyle" to "feed").inFeedColumns(2).span)
        assertEquals(GRID_TRACKS, item("cardStyle" to "feed").inFeedColumns(1).span)
        // Other card styles keep the layout the definition asked for.
        assertEquals(GRID_TRACKS, item("cardStyle" to "compact").inFeedColumns(2).span)
    }
}
