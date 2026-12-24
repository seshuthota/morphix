package com.morphix.assistant

import com.morphix.agent.Agent
import com.morphix.agent.AgentOutcome
import com.morphix.agent.AgentTools
import com.morphix.agent.ChatMessage
import com.morphix.agent.ChatModel
import com.morphix.agent.ModelProfile
import com.morphix.agent.OpenAiCompatChatModel
import com.morphix.agent.PathRequests
import com.morphix.agent.UrlConnectionPost
import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.PageResult
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.data.youtube.NewPipeDownloader
import com.morphix.data.youtube.NewPipeInitializer
import com.morphix.data.youtube.YoutubeVideoSource
import com.morphix.runtime.definition.defaultExperience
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
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Writes the learning paths a real model builds from real YouTube searches to `build/path-live.txt`,
 * to be read by a person: whether the topics and videos are good is not something code can judge.
 *
 * Off unless `MORPHIX_PATH_LIVE=1`, with the `OPENAI_COMPAT_*` settings in the environment. It sends
 * the made-up requests below and the default layout, and stops searching after [MAX_SEARCHES].
 */
class LearningPathLiveTest {

    private class SearchCore(private val source: YoutubeVideoSource, private val searches: AtomicInteger) : MorphixCore {
        private val found = java.util.concurrent.ConcurrentHashMap<String, Row.Video>()

        /** The one path of this run, as applied; the first lessons count as watched. */
        var lessons = emptyList<Row.Video>()
        private var collection: Row.Collection? = null
        val pathTitle get() = collection?.name.orEmpty()

        fun apply(actions: List<Action>) = actions.forEach { action ->
            when (action) {
                is Action.CollectionCreate -> collection = Row.Collection(action.id!!, action.name)

                is Action.CollectionAddItem -> lessons += found.getValue(action.videoId).copy(fields = action.fields)

                is Action.CollectionRemoveItem -> lessons = lessons.filter { it.id != action.videoId }

                is Action.CollectionArrange -> lessons = action.items.map { item ->
                    lessons.first { it.id == item.videoId }.let { it.copy(fields = it.fields + item.fields) }
                }

                else -> log += "not applied: $action"
            }
        }

        val log: MutableList<String> = Collections.synchronizedList(mutableListOf())
        override val catalog = CapabilityCatalog.Default
        override val events: SharedFlow<AppEvent> = MutableSharedFlow()
        override suspend fun loadMore(query: Query, cursor: String): PageResult = error("not paged")
        override suspend fun perform(action: Action): ActionResult = error("nothing runs before Apply")

        override fun observe(query: Query): Flow<QueryState> = flow {
            val rows = if (query.source == Sources.SEARCH && searches.incrementAndGet() <= MAX_SEARCHES) {
                val text = query.params.getValue("text")
                val found = runCatching { source.search(text, SearchFilter.Videos).items }
                    .onFailure { log += "search failed: $text: ${it.message}" }.getOrDefault(emptyList())
                found.filterIsInstance<SearchResultItem.Video>().map { it.item }
                    .filter {
                        (it.durationSec ?: 0) >= (query.filters.durationMinSec ?: 0) &&
                            !(query.filters.isShort == false && it.isShort)
                    }
                    .take(query.limit)
                    .map {
                        Row.Video(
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
                    .also { log += "search: $text -> ${it.size}" }
            } else if (query.source == Sources.COLLECTION && query.params["collectionId"] == collection?.id) {
                lessons
            } else if (query.source == Sources.COLLECTIONS) {
                listOfNotNull(collection?.copy(itemCount = lessons.size))
            } else {
                emptyList()
            }
            rows.filterIsInstance<Row.Video>().forEach { found[it.id] = it }
            emit(QueryState.Data(rows, null))
        }
    }

    @Test
    fun `write the paths a model builds`() = runBlocking {
        assumeTrue(System.getenv("MORPHIX_PATH_LIVE") == "1")
        val profile = ModelProfile(
            System.getenv("OPENAI_COMPAT_BASE_URL"),
            System.getenv("OPENAI_COMPAT_MODEL"),
            ModelProfile.keys(System.getenv("OPENAI_COMPAT_API_KEY")),
        )
        val initializer = NewPipeInitializer(NewPipeDownloader(NewPipeDownloader.client(OkHttpClient.Builder())))
        initializer.initializeNow(Locale.US)
        val source = YoutubeVideoSource(initializer)
        val searches = AtomicInteger()
        val report = File("build/path-live.txt").apply { writeText("") }
        val wanted = System.getenv("MORPHIX_PATH_REQUESTS")?.split('|') ?: REQUESTS
        wanted.chunked(AT_ONCE).forEach { some ->
            some.map { request -> async(Dispatchers.IO) { run(request, profile, source, searches) } }.awaitAll().forEach(report::appendText)
        }
        report.appendText("searches: ${searches.get()}\n")
    }

    private suspend fun run(request: String, profile: ModelProfile, source: YoutubeVideoSource, searches: AtomicInteger): String {
        val core = SearchCore(source, searches)
        var calls = 0
        var tokens = 0
        // What each call cost: the time, and how much of the answer was hidden reasoning.
        val post = UrlConnectionPost()
        val real = OpenAiCompatChatModel(profile, { url, bearer, json, session ->
            val sent = System.currentTimeMillis()
            post.post(url, bearer, json, session).also { reply ->
                val usage = Regex("\"usage\":.*").find(reply.body)?.value.orEmpty()
                fun count(name: String) = Regex("\"$name\":\\s*(\\d+)").find(usage)?.groupValues?.get(1)
                core.log +=
                    "call ${reply.status}: ${(System.currentTimeMillis() - sent) / 100 / 10.0} s, out ${count("completion_tokens")}, " +
                    "reasoning ${count("reasoning_tokens")}, cached ${count("cached_tokens")} of ${count("prompt_tokens")}"
            }
        })
        val model = ChatModel { ask ->
            real.complete(ask).also {
                calls++
                tokens += it.promptTokens
                core.log += "  -> ${it.toolCalls.joinToString { call -> "${call.name} ${call.arguments}" }.take(500)}"
            }
        }
        // "first >> then": what the first builds is applied, and the second asks to change it.
        val steps = request.split(">>").map(String::trim)
        var layout = defaultExperience()
        steps.dropLast(1).forEach { step ->
            val built = Agent(model, AgentTools(core, { layout })).run(step).outcome as? AgentOutcome.Proposed
            layout = built?.proposal?.preview ?: return "=== $request\nthe first step built nothing\n\n"
            core.apply(built.actions?.actions.orEmpty())
        }
        val before = core.lessons
        core.log.clear()
        calls = 0
        // "first >> not understood 2": what the button on the path's second lesson sends.
        val lesson = Regex("not understood (\\d+)").matchEntire(steps.last())?.let { before[it.groupValues[1].toInt() - 1].title }
        val last = lesson?.let { PathRequests.easierLesson(it, core.pathTitle) } ?: steps.last()
        val asked = System.currentTimeMillis()
        val agent = Agent(model, AgentTools(core, { layout }))
        val result = if (lesson != null) agent.easierLesson(lesson, core.pathTitle) else agent.run(last)
        return buildString {
            appendLine("=== $request")
            appendLine(last)
            appendLine(
                "$calls model calls, $tokens prompt tokens, ${(System.currentTimeMillis() - asked) / 1000} s, steps ${result.steps}"
            )
            core.log.forEach { appendLine("  $it") }
            // Every change call and its answer, when a run did not end in a card.
            if (result.outcome is AgentOutcome.Failed) {
                result.conversation.forEach { message ->
                    if (message is ChatMessage.Assistant) {
                        message.toolCalls.forEach {
                            appendLine("  -> ${it.name} ${it.arguments.toString().take(700)}")
                        }
                    }
                    if (message is ChatMessage.Tool &&
                        message.name != AgentTools.FIND_LESSONS
                    ) {
                        appendLine("  <- ${message.content.take(700)}")
                    }
                }
            }
            result.conversation.filterIsInstance<ChatMessage.Tool>().forEach { tool ->
                if (tool.name == AgentTools.FIND_LESSONS || tool.content.startsWith("{\"ok\":false")) {
                    appendLine("  <- ${tool.name}: ${tool.content.take(9_000)}")
                }
            }
            when (val outcome = result.outcome) {
                is AgentOutcome.Reply -> appendLine("REPLY ${outcome.text}")

                is AgentOutcome.Failed -> appendLine("FAILED ${outcome.reason}")

                is AgentOutcome.Proposed -> {
                    appendLine("CARD ${outcome.proposal?.summary ?: outcome.actions?.summary}")
                    outcome.proposal?.requirements?.forEach { appendLine("  [${it.status}] ${it.text} ${it.reason.orEmpty()}") }
                    outcome.actions?.let { shown ->
                        shown.actions.zip(shown.lines).forEach { (action, line) ->
                            val why = (action as? Action.CollectionAddItem)?.fields?.get("why")
                            appendLine("  $line${why?.let { "   -- $it" }.orEmpty()}")
                        }
                        if (before.isNotEmpty()) {
                            core.apply(shown.actions)
                            appendLine("  BEFORE")
                            before.forEach { appendLine("    ${it.fields["topic"]}: ${it.title}") }
                            appendLine("  AFTER")
                            core.lessons.forEach { appendLine("    ${it.fields["topic"]}: ${it.title} ${it.fields["why"].orEmpty()}") }
                        }
                    }
                }
            }
            appendLine()
        }
    }

    private companion object {
        val MAX_SEARCHES = System.getenv("MORPHIX_PATH_SEARCHES")?.toIntOrNull() ?: 60
        const val AT_ONCE = 3
        val REQUESTS = listOf(
            "I want to learn inference engineering",
            "Teach me to bake sourdough bread",
            "I already know Python, make me a step by step guide to learning Rust",
            "I'm in high school and want to understand calculus from scratch",
            "Make a course on music theory for guitar players",
        )
    }
}
