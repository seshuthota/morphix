package com.morphix.assistant

import com.morphix.agent.Agent
import com.morphix.agent.AgentOutcome
import com.morphix.agent.AgentTools
import com.morphix.agent.ChatMessage
import com.morphix.agent.ChatModel
import com.morphix.agent.ModelProfile
import com.morphix.agent.OpenAiCompatChatModel
import com.morphix.agent.PlayingVideo
import com.morphix.agent.SpokenVideo
import com.morphix.agent.VideoReader
import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.PageResult
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.parseTimestamp
import com.morphix.data.youtube.NewPipeDownloader
import com.morphix.data.youtube.NewPipeInitializer
import com.morphix.data.youtube.YoutubeVideoSource
import com.morphix.media.CaptionReader
import com.morphix.runtime.definition.defaultExperience
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Asks a real model about real videos and writes the answers to `build/video-live.txt`, each time it
 * names beside what is said there, to be read by a person.
 *
 * Off unless `MORPHIX_VIDEO_LIVE=1`, with the `OPENAI_COMPAT_*` settings in the environment. It sends
 * the questions below, the captions of those videos and the default layout.
 */
class VideoQuestionLiveTest {

    private object NoCore : MorphixCore {
        override val catalog = CapabilityCatalog.Default
        override val events: SharedFlow<AppEvent> = MutableSharedFlow()
        override fun observe(query: Query): Flow<QueryState> = flowOf(QueryState.Data(emptyList(), null))
        override suspend fun loadMore(query: Query, cursor: String): PageResult = error("not paged")
        override suspend fun perform(action: Action): ActionResult = error("nothing runs before Apply")
    }

    /** [video] is an id, or `search:` and words for the first result; [at] is where the user is. */
    private data class Case(val video: String, val at: String, val questions: List<String>)

    @Test
    fun `write what a model answers about videos`() = runBlocking {
        assumeTrue(System.getenv("MORPHIX_VIDEO_LIVE") == "1")
        val profile = ModelProfile(
            System.getenv("OPENAI_COMPAT_BASE_URL"),
            System.getenv("OPENAI_COMPAT_MODEL"),
            ModelProfile.keys(System.getenv("OPENAI_COMPAT_API_KEY")),
        )
        val client = OkHttpClient()
        val initializer = NewPipeInitializer(NewPipeDownloader(NewPipeDownloader.client(OkHttpClient.Builder())))
        initializer.initializeNow(Locale.US)
        val source = YoutubeVideoSource(initializer)
        val report = File("build/video-live.txt").apply { writeText("") }
        CASES.map { case ->
            async(Dispatchers.IO) { runCatching { ask(case, profile, source, CaptionReader(client)) }.getOrElse { "=== $case\n$it\n\n" } }
        }.awaitAll().forEach(report::appendText)
    }

    private suspend fun ask(case: Case, profile: ModelProfile, source: YoutubeVideoSource, captions: CaptionReader): String {
        val id = if (case.video.startsWith("search:")) {
            source.search(case.video.removePrefix("search:"), SearchFilter.Videos).items
                .filterIsInstance<SearchResultItem.Video>().first { !it.item.isShort }.item.id
        } else {
            case.video
        }
        val details = source.streamDetails(id)
        val text = captions.read(details.captions)
        val video = SpokenVideo(
            id,
            details.video.title,
            details.video.channelName,
            details.video.durationSec,
            details.description,
            details.chapters.map { SpokenVideo.Line(it.startMs, it.title) },
            text?.languageCode,
            text?.lines.orEmpty().map { SpokenVideo.Line(it.startMs, it.text) },
        )
        val reader = object : VideoReader {
            override fun playing() = PlayingVideo(id, parseTimestamp(case.at)!! * 1_000L)
            override suspend fun read(videoId: String) = video.takeIf { it.id == videoId }
        }
        var tokens = 0
        val real = OpenAiCompatChatModel(profile)
        val agent =
            Agent(
                ChatModel { ask ->
                    real.complete(ask).also { tokens += it.promptTokens }
                },
                AgentTools(NoCore, { defaultExperience() }, videos = reader)
            )
        return buildString {
            appendLine("=== $id ${video.title} | ${video.durationSec} s, tracks ${details.captions.map { it.languageCode }}")
            appendLine("read ${video.language}, ${video.lines.size} lines, ${video.lines.sumOf { it.text.length }} chars")
            var history = emptyList<ChatMessage>()
            case.questions.forEach { question ->
                val started = System.currentTimeMillis()
                tokens = 0
                val result = agent.run(question, history)
                history = result.conversation
                val calls = result.conversation.takeLastWhile { it !is ChatMessage.User }.filterIsInstance<ChatMessage.Assistant>()
                    .flatMap { it.toolCalls }.map { "${it.name}${it.arguments}" }
                appendLine("--- $question  [$tokens tokens, ${(System.currentTimeMillis() - started) / 1000} s] $calls")
                val answer = when (val outcome = result.outcome) {
                    is AgentOutcome.Reply -> "${outcome.text}\n(about ${outcome.about})"
                    is AgentOutcome.Failed -> "FAILED ${outcome.reason}"
                    is AgentOutcome.Proposed -> "PROPOSED ${outcome.proposal?.summary ?: outcome.actions?.summary}"
                }
                appendLine(answer)
                Regex("""(?:\d{1,2}:)?\d{1,3}:\d{2}""").findAll(answer).map { it.value }.distinct().forEach { time ->
                    val at = (parseTimestamp(time) ?: return@forEach) * 1_000L
                    val said = video.lines.filter { it.startMs in at - 1_000..at + 15_000 }.joinToString(" ") { it.text }
                    appendLine("    $time ${said.take(170)}")
                }
            }
            appendLine()
        }
    }

    private companion object {
        val CASES = listOf(
            Case(
                "aircAruvnKk",
                "8:30",
                listOf("Summarise this video", "what did that just mean? explain it simply", "does he talk about convolutional networks?")
            ),
            Case(
                "kCc8FmEb1nY",
                "10:00",
                listOf("What are the main points?", "where does he explain why we divide by the square root of the head size?")
            ),
            Case(
                "search:Quantencomputer einfach erklärt",
                "1:00",
                listOf("Summarise this in English", "Worum geht es in den ersten zwei Minuten?")
            ),
            Case("search:rain sounds for sleeping 1 hour no talking", "1:00", listOf("Summarise this video")),
        )
    }
}
