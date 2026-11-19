package com.morphix.core.designsystem.image

import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.size.Dimension

/**
 * Which YouTube thumbnail a wide card loads. List results carry small ones (320×180, 336×188),
 * stretched over four times on a full-width card; YouTube also serves every video at fixed URLs
 * in 640×480 (`sddefault`, letterboxed, ~70 KB) and 1280×720 (`hq720`, ~200 KB).
 */
object ThumbnailPolicy {
    enum class Tier { Sharp, Medium, Small }

    /** Set from the Thumbnail quality setting and the current connection. */
    @Volatile
    var tier: Tier = Tier.Sharp

    /** Below this drawn width the list's own small thumbnail is already sharp. */
    private const val SMALL_MAX_PX = 400
    private val videoPath = Regex("""ytimg\.com/vi(?:_webp)?/([A-Za-z0-9_-]{11})/""")

    /** The URL to load instead of [url] for an image drawn [widthPx] wide, or null to keep it. */
    fun replacement(url: String, widthPx: Int, tier: Tier = this.tier): String? {
        if (widthPx <= SMALL_MAX_PX || tier == Tier.Small) return null
        val id = videoPath.find(url)?.groupValues?.get(1) ?: return null
        val name = if (tier == Tier.Sharp) "hq720.jpg" else "sddefault.jpg"
        if (url.contains("/maxresdefault.") || url.endsWith("/$name")) return null
        return "https://i.ytimg.com/vi/$id/$name"
    }
}

/**
 * Swaps a small YouTube thumbnail for a larger one once Coil knows the drawn size, and falls back
 * to the original when a video has no larger version. No per-card measuring in composition.
 */
class ThumbnailInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        val width = (chain.size.width as? Dimension.Pixels)?.px ?: return chain.proceed()
        val better = ThumbnailPolicy.replacement(url, width) ?: return chain.proceed()
        val result = chain.withRequest(chain.request.newBuilder().data(better).build()).proceed()
        return if (result is ErrorResult) chain.proceed() else result
    }
}
