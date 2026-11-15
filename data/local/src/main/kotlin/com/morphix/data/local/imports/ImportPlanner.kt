package com.morphix.data.local.imports

import com.morphix.core.model.ChannelSummary
import com.morphix.data.local.util.ChannelUrls
import com.morphix.data.local.util.mapBounded

/**
 * Turns parsed rows into de-duplicated subscriptions. Rows without a `/channel/UC...` URL are
 * resolved through [resolve] (at most [RESOLVE_CONCURRENCY] at a time); when resolution fails the
 * normalized URL becomes the channel id so nothing valid is dropped.
 */
object ImportPlanner {
    const val RESOLVE_CONCURRENCY = 4

    suspend fun plan(
        candidates: List<ImportedChannel>,
        existingChannelIds: Set<String>,
        existingUrls: Set<String>,
        resolve: ChannelResolver,
    ): ImportPlan {
        val errors = ErrorLog()
        val urlsNeedingResolution = candidates
            .map { it.url.trim() }
            .filter { it.isNotEmpty() && ChannelUrls.channelIdFromUrl(it) == null }
            .distinct()
        val resolved = resolveAll(urlsNeedingResolution, resolve)

        val seenIds = existingChannelIds.toMutableSet()
        val seenUrls = existingUrls.toMutableSet()
        val subscriptions = ArrayList<PlannedSubscription>(candidates.size)
        var skipped = 0
        var failed = 0

        candidates.forEachIndexed { index, candidate ->
            val url = candidate.url.trim()
            if (url.isEmpty()) {
                failed++
                errors.add("Entry ${index + 1}: missing channel URL")
                return@forEachIndexed
            }
            val canonical = ChannelUrls.normalize(url) ?: url.trimEnd('/')
            val summary = resolved[url] ?: resolved[canonical]
            val resolvedUrl = summary?.url?.let(ChannelUrls::normalize)
            val channelId = candidate.channelId?.takeIf { it.isNotBlank() }
                ?: ChannelUrls.channelIdFromUrl(canonical)
                ?: summary?.id?.takeIf { it.isNotBlank() }
            val effectiveId = channelId ?: canonical

            val duplicateUrl = resolvedUrl != null && resolvedUrl in seenUrls
            if (effectiveId in seenIds || canonical in seenUrls || duplicateUrl) {
                skipped++
                return@forEachIndexed
            }

            val name = candidate.name?.takeIf { it.isNotBlank() }
                ?: summary?.name?.takeIf { it.isNotBlank() }
                ?: ChannelUrls.displayNameFromUrl(canonical)
                ?: canonical
            subscriptions += PlannedSubscription(
                channelId = effectiveId,
                url = canonical,
                name = name,
                avatarUrl = candidate.avatarUrl ?: summary?.avatarUrl,
            )
            seenIds += effectiveId
            seenUrls += canonical
            if (resolvedUrl != null) seenUrls += resolvedUrl
        }
        return ImportPlan(subscriptions, skipped, failed, errors.toList())
    }

    private suspend fun resolveAll(
        urls: List<String>,
        resolve: ChannelResolver,
    ): Map<String, ChannelSummary> {
        if (urls.isEmpty()) return emptyMap()
        return urls.mapBounded(RESOLVE_CONCURRENCY) { url -> url to resolve.resolve(url) }
            .mapNotNull { (url, summary) -> summary?.let { url to it } }
            .toMap()
    }
}
