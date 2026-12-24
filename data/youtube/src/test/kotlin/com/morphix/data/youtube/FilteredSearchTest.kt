package com.morphix.data.youtube

import com.morphix.core.model.VideoSearchOptions
import com.morphix.core.model.VideoSearchOptions.Length
import com.morphix.core.model.VideoSearchOptions.Order
import com.morphix.core.model.VideoSearchOptions.Uploaded
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FilteredSearchTest {
    /** The values YouTube's own page and API were seen to accept on 2026-12-24. */
    @Test
    fun `options become the value YouTube expects`() {
        fun params(uploaded: Uploaded = Uploaded.Any, length: Length = Length.Any, order: Order = Order.Relevance) =
            FilteredSearch.searchParams(VideoSearchOptions(uploaded, length, order))
        assertEquals("EgIQAQ==", params())
        assertEquals("CAMSAhAB", params(order = Order.Views))
        assertEquals("EgQIAhAB", params(Uploaded.Today))
        assertEquals("EgQQARgC", params(length = Length.Long))
        assertEquals("EgQQARgD", params(length = Length.Medium))
        assertEquals("CAMSBggDEAEYAg==", params(Uploaded.Week, Length.Long, Order.Views))
    }
}
