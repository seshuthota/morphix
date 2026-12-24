package com.morphix.data.youtube

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import com.morphix.core.model.VideoSearchOptions
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector

/** The first page of a video search with YouTube's own filters, in the form the extractor pages on from. */
internal object FilteredSearch {
    private const val NEXT_URL = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"

    fun firstPage(extractor: SearchExtractor, query: String, options: VideoSearchOptions): InfoItemsPage<InfoItem> {
        val localization = extractor.extractorLocalization
        val body = JsonWriter.string(
            YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, extractor.extractorContentCountry)
                .value("query", query)
                .value("params", searchParams(options))
                .done(),
        ).toByteArray()
        return page(YoutubeParsingHelper.getJsonPostResponse("search", body, localization), extractor)
    }

    internal fun page(response: JsonObject, extractor: SearchExtractor): InfoItemsPage<InfoItem> {
        val results = response.getObject("contents").getObject("twoColumnSearchResultsRenderer")
            .getObject("primaryContents").getObject("sectionListRenderer")
        if (!results.has("contents")) throw ParsingException("No search results section")
        val sections = results.getArray("contents").filterIsInstance<JsonObject>()
        val collector = StreamInfoItemsCollector(extractor.serviceId)
        sections.flatMap { it.getObject("itemSectionRenderer").getArray("contents").filterIsInstance<JsonObject>() }
            .filter { it.has("videoRenderer") }
            .forEach { collector.commit(YoutubeStreamInfoItemExtractor(it.getObject("videoRenderer"), extractor.timeAgoParser)) }
        val token = sections.firstNotNullOfOrNull { section ->
            section.getObject("continuationItemRenderer").getObject("continuationEndpoint")
                .getObject("continuationCommand").getString("token")
        }
        return InfoItemsPage(collector.items.toList<InfoItem>(), token?.let { Page(NEXT_URL, it) }, collector.errors)
    }

    /**
     * YouTube's `sp` value: a small protobuf message, base64. Field 1 is the order; field 2 holds
     * the filters: 1 the upload date, 2 the type (1 is video), 3 the length. Every number is below
     * 128, so each is one byte.
     */
    internal fun searchParams(options: VideoSearchOptions): String {
        val date = when (options.uploaded) {
            VideoSearchOptions.Uploaded.Any -> 0
            VideoSearchOptions.Uploaded.Today -> 2
            VideoSearchOptions.Uploaded.Week -> 3
            VideoSearchOptions.Uploaded.Month -> 4
            VideoSearchOptions.Uploaded.Year -> 5
        }
        val length = when (options.length) {
            VideoSearchOptions.Length.Any -> 0
            VideoSearchOptions.Length.Short -> 1
            VideoSearchOptions.Length.Long -> 2
            VideoSearchOptions.Length.Medium -> 3
        }
        val order = if (options.order == VideoSearchOptions.Order.Views) 3 else 0
        val filters = field(1, date) + field(2, 1) + field(3, length)
        val message = field(1, order) + byteArrayOf(0x12, filters.size.toByte()) + filters
        return java.util.Base64.getEncoder().encodeToString(message)
    }

    private fun field(number: Int, value: Int): ByteArray =
        if (value == 0) ByteArray(0) else byteArrayOf((number shl 3).toByte(), value.toByte())
}
