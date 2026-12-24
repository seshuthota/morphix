package com.morphix.assistant

import com.morphix.agent.Agent
import com.morphix.agent.AgentOutcome
import com.morphix.agent.AgentTools
import com.morphix.agent.ChatMessage
import com.morphix.agent.ChatModel
import com.morphix.agent.ModelProfile
import com.morphix.agent.OpenAiCompatChatModel
import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.FeedRule
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.MorphixJson
import com.morphix.core.api.PageResult
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.RuleAmount
import com.morphix.core.api.RuleReport
import com.morphix.core.api.Sources
import com.morphix.core.api.TopicParams
import com.morphix.core.api.VideoFilters
import com.morphix.core.kernel.VideoLists
import com.morphix.core.model.ChannelTab
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.TitleWords
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoSearchOptions
import com.morphix.data.youtube.NewPipeDownloader
import com.morphix.data.youtube.NewPipeInitializer
import com.morphix.data.youtube.YoutubeVideoSource
import com.morphix.runtime.definition.QuerySpec
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.definition.query
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Writes the feeds a real model builds, and the real YouTube videos that land in them, to
 * `build/feed-live.txt`, to be read by a person: a feed can be valid and still be a poor feed.
 *
 * Off unless `MORPHIX_FEED_LIVE=1`, with the `OPENAI_COMPAT_*` settings in the environment. It sends
 * the made-up requests below and the default layout, and stops asking YouTube after [MAX_FETCHES].
 */
class FeedLiveTest {

    /** Answers the remote sources from YouTube the way the kernel does; what is on the device is empty. */
    private class FeedCore(private val source: YoutubeVideoSource, private val fetches: AtomicInteger) : MorphixCore {
        private val lists = VideoLists(source)
        val log: MutableList<String> = Collections.synchronizedList(mutableListOf())
        override val catalog = CapabilityCatalog.Default
        override val events: SharedFlow<AppEvent> = MutableSharedFlow()
        override suspend fun loadMore(query: Query, cursor: String): PageResult = error("not paged")
        override suspend fun perform(action: Action): ActionResult = error("nothing runs before Apply")

        override fun observe(query: Query): Flow<QueryState> = flow {
            // For you needs a watch history, so only its rules' own videos are looked at: see [rule].
            val reports = query.rules.map {
                val less = it.amount == RuleAmount.Less
                RuleReport(it.id, before = if (less) 5 else 1, after = if (less) 2 else 8, of = 20, available = 20)
            }
            emit(QueryState.Data(videos(query).map(::row), null, rules = reports))
        }

        suspend fun videos(query: Query): List<VideoItem> {
            val found = when (query.source) {
                Sources.SEARCH -> fetch("search ${query.params}") {
                    val options = VideoSearchOptions.of(query.params)
                    val text = query.params.getValue("text")
                    val page = if (options.isDefault) source.search(text, SearchFilter.Videos) else source.searchVideos(text, options)
                    page.items.filterIsInstance<SearchResultItem.Video>().map { it.item }
                }

                Sources.TOPIC -> fetch("topic ${query.params}") {
                    lists.topic(query.params, query.filters.uploadedWithinDays, System.currentTimeMillis()).orEmpty()
                }

                Sources.CHANNEL_VIDEOS -> fetch("channel ${query.params}") {
                    source.channelTab(query.params.getValue("channel"), ChannelTab.Videos).items
                }

                else -> emptyList()
            }
            return found.filter { it.passes(query.filters) }.take(query.limit)
        }

        /** What a rule for more of something adds to For you. */
        suspend fun rule(rule: FeedRule): List<VideoItem> {
            val from = rule.from
            return when {
                rule.amount == RuleAmount.Less -> emptyList()
                from?.source == Sources.TOPIC -> videos(Query(from.source, TopicParams.forRule(from.params)))
                from != null -> videos(Query(from.source, from.params))
                rule.match.about.isNotEmpty() -> videos(Query(Sources.SEARCH, mapOf("text" to rule.match.about.first())))
                else -> emptyList()
            }
        }

        private suspend fun fetch(what: String, block: suspend () -> List<VideoItem>): List<VideoItem> {
            if (fetches.incrementAndGet() > MAX_FETCHES) return emptyList<VideoItem>().also { log += "$what: over the cap" }
            return runCatching { block() }.onFailure { log += "$what failed: ${it.message}" }.getOrDefault(emptyList())
                .also { log += "$what -> ${it.size}" }
        }

        private fun VideoItem.passes(filters: VideoFilters): Boolean {
            val length = durationSec ?: 0
            val days = uploadedAt?.let { (System.currentTimeMillis() - it) / DAY_MS }
            return length >= (filters.durationMinSec ?: 0) &&
                length <= (filters.durationMaxSec ?: Long.MAX_VALUE) &&
                !(filters.isShort == false && isShort) &&
                !(filters.isLive == false && isLive) &&
                (filters.titleContainsAny.isEmpty() || filters.titleContainsAny.any { title.contains(it, ignoreCase = true) }) &&
                !TitleWords.mentionsAny(title, filters.titleContainsNone) &&
                filters.uploadedWithinDays?.let { days != null && days <= it } != false
        }

        private fun row(it: VideoItem) = Row.Video(
            id = it.id,
            url = it.url,
            title = it.title,
            channelId = it.channelId,
            channelName = it.channelName,
            channelUrl = it.channelUrl,
            durationSec = it.durationSec,
            uploadedAt = it.uploadedAt,
            viewCount = it.viewCount,
        )
    }

    @Test
    fun `write the feeds a model builds`() = runBlocking {
        assumeTrue(System.getenv("MORPHIX_FEED_LIVE") == "1")
        val profile = ModelProfile(
            System.getenv("OPENAI_COMPAT_BASE_URL"),
            System.getenv("OPENAI_COMPAT_MODEL"),
            ModelProfile.keys(System.getenv("OPENAI_COMPAT_API_KEY")),
        )
        val initializer = NewPipeInitializer(NewPipeDownloader(NewPipeDownloader.client(OkHttpClient.Builder())))
        initializer.initializeNow(Locale.US)
        val source = YoutubeVideoSource(initializer)
        val fetches = AtomicInteger()
        val report = File("build/feed-live.txt").apply { writeText("") }
        val wanted = System.getenv("MORPHIX_FEED_REQUESTS")?.split('|') ?: REQUESTS
        wanted.chunked(AT_ONCE).forEach { some ->
            some.map { request -> async(Dispatchers.IO) { run(request, profile, source, fetches) } }.awaitAll().forEach(report::appendText)
        }
        report.appendText("fetches: ${fetches.get()}\n")
    }

    private suspend fun run(request: String, profile: ModelProfile, source: YoutubeVideoSource, fetches: AtomicInteger): String {
        val core = FeedCore(source, fetches)
        var calls = 0
        val real = OpenAiCompatChatModel(profile)
        val model = ChatModel { ask -> real.complete(ask).also { calls++ } }
        var before = defaultExperience()
        val started = System.currentTimeMillis()
        // "first >> then": what the first builds is applied, and the second asks to change it.
        val steps = request.split(">>").map(String::trim)
        steps.dropLast(1).forEach { step ->
            val built = Agent(model, AgentTools(core, { before })).run(step).outcome
            (built as? AgentOutcome.Proposed)?.proposal?.let { before = it.preview }
                ?: return "=== $request\nfirst step built nothing: $built\n\n"
        }
        val result = Agent(model, AgentTools(core, { before })).run(steps.last())
        return buildString {
            appendLine("=== $request")
            appendLine("$calls model calls, ${(System.currentTimeMillis() - started) / 1000} s")
            result.conversation.filterIsInstance<ChatMessage.Tool>().filter { it.content.startsWith("{\"ok\":false") }
                .forEach { appendLine("  <- ${it.name}: ${it.content.take(1_200)}") }
            when (val outcome = result.outcome) {
                is AgentOutcome.Reply -> appendLine("REPLY ${outcome.text}")

                is AgentOutcome.Failed -> appendLine("FAILED ${outcome.reason}")

                is AgentOutcome.Proposed -> {
                    appendLine("CARD ${outcome.proposal?.summary ?: outcome.actions?.summary}")
                    outcome.proposal?.requirements?.forEach { appendLine("  [${it.status}] ${it.text} ${it.reason.orEmpty()}") }
                    outcome.actions?.lines?.forEach { appendLine("  action: $it") }
                    outcome.proposal?.preview?.let { after ->
                        val tabs = after.navigation.tabs.map { it.label }
                        if (after.navigation != before.navigation) appendLine("  tabs: $tabs")
                        after.dataSources.filter { (name, spec) -> before.dataSources[name] != spec }
                            .forEach { (name, spec) -> append(feed(name, spec, after.query(name, emptyMap()), core)) }
                    }
                }
            }
            core.log.forEach { appendLine("  $it") }
            appendLine()
        }
    }

    private suspend fun feed(name: String, spec: QuerySpec, query: Query?, core: FeedCore): String = buildString {
        appendLine("  FEED $name ${MorphixJson.encodeToString(spec)}")
        val lists = if (spec.rules.isEmpty()) {
            listOf("" to query?.let { core.videos(it) }.orEmpty())
        } else {
            spec.rules.map { "rule ${it.id}" to core.rule(it) }
        }
        lists.forEach { (label, videos) ->
            if (label.isNotEmpty()) appendLine("   $label")
            videos.forEach { video ->
                val days = video.uploadedAt?.let { (System.currentTimeMillis() - it) / DAY_MS }
                appendLine(
                    "    ${days ?: "?"} d, ${video.viewCount ?: "?"} views, ${(video.durationSec ?: 0) / 60} min | " +
                        "${video.title} | ${video.channelName}"
                )
            }
        }
    }

    private companion object {
        val MAX_FETCHES = System.getenv("MORPHIX_FEED_FETCHES")?.toIntOrNull() ?: 60
        const val AT_ONCE = 6
        const val DAY_MS = 24L * 60 * 60 * 1000
        val REQUESTS = listOf(
            "Create a separate feed for the latest AI research",
            "Add more Rust programming to my main feed",
            "Make me a feed of new videos about home espresso and specialty coffee, no Shorts",
            "I want a Formula 1 feed with race analysis and news, nothing older than a week",
            "Less politics and more woodworking in my home feed",
            "Give me a separate feed for indie game development from good channels",
            "Create a feed for AI news >> Add robotics to my AI feed and leave out videos about stocks",
        )
    }
}
