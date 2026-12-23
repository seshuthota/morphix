package com.morphix.agent

import com.morphix.core.api.Part
import com.morphix.core.api.Row
import com.morphix.core.api.Sources

/**
 * What a user might ask Morphix to become, across everything that can be morphed. This is a
 * survey, not a test suite: no request has a right answer written down. [SurveyTest] runs them
 * through a live model and records what the Assistant built, what it marked unsupported and why,
 * so the gaps can be sorted into missing building blocks, Assistant mistakes and out-of-scope wishes
 * (plan P11).
 */
object SurveyRequests {

    enum class Area { Feed, Interface, Feature, Behaviour, OutOfScope }

    data class Request(val id: String, val area: Area, val text: String)

    private fun feed(id: String, text: String) = Request(id, Area.Feed, text)
    private fun ui(id: String, text: String) = Request(id, Area.Interface, text)
    private fun feature(id: String, text: String) = Request(id, Area.Feature, text)
    private fun behave(id: String, text: String) = Request(id, Area.Behaviour, text)
    private fun outside(id: String, text: String) = Request(id, Area.OutOfScope, text)

    val all: List<Request> = listOf(
        // The feed: what is in it, how it ranks and mixes.
        feed("feed-less-news", "Show me less news and politics in my feed."),
        feed("feed-no-reactions", "No reaction videos or drama channels in For you, please."),
        feed("feed-long-form", "I want more long-form videos in my feed, 20 minutes or more."),
        feed("feed-discover", "Put videos from channels I've never watched into a separate Discover section on Home."),
        feed("feed-hide-watched", "Hide videos I've already watched from Home."),
        feed("feed-subs-only", "Make my Home feed only my subscriptions, newest first."),
        feed("feed-music-mix", "Mix one music video into my feed for every five other videos."),
        feed("feed-fresh", "Don't show me anything older than a month on Home."),
        feed("feed-more-channels", "Show me more from Veritasium and Kurzgesagt."),
        feed("feed-clickbait", "Stop recommending videos with all-caps clickbait titles."),
        feed("feed-time-of-day", "On weekday mornings show me only short videos, and long ones in the evening."),
        feed("feed-trending-tech", "Add a trending tech section to Home."),
        feed("feed-similar-last", "Show me videos similar to the last one I finished."),
        feed("feed-no-short", "Hide videos under 2 minutes everywhere."),
        feed("feed-deep-dives", "Give me a Deep dives feed: long videos from the channels I watch most."),

        // The interface: layout, look, what each screen shows.
        ui("ui-grid", "Make Home a two-column grid with big thumbnails."),
        ui("ui-minimal", "Minimal look: no view counts and no channel avatars on cards."),
        ui("ui-tabs", "Move Library to the first tab and remove the Subscriptions tab."),
        ui("ui-no-comments", "Hide comments on the video page."),
        ui("ui-description-first", "On the video page, show the description above the related videos."),
        ui("ui-accent", "Use a purple accent colour and more rounded cards."),
        ui("ui-big-text", "Make the text bigger everywhere."),
        ui("ui-search-home", "Put a search bar at the top of Home."),
        ui("ui-rename-home", "Rename the Home tab to Feed."),
        ui("ui-chapters", "Show the video's chapters as a list under the player."),
        ui("ui-no-likes", "Hide like counts."),
        ui("ui-compact-subs", "Use a compact list for Subscriptions."),
        ui("ui-progress-bars", "Show a watch progress bar on every thumbnail."),

        // New screens and features built from the parts.
        feature("feat-inbox", "Make a Watch later inbox tab: saved videos oldest first, and a video leaves it once I've watched it."),
        feature("feat-cooking", "A cooking space with recipes I save and new videos from my favourite cooking channels."),
        feature("feat-podcasts", "A Podcasts tab with long videos from podcast channels I follow, playing audio-only."),
        feature("feat-stats", "A dashboard showing how much I watched this week and my top channels."),
        feature("feat-kids", "A Kids screen that only shows videos from channels I pick."),
        feature("feat-music", "A Music tab with my liked music and a shuffle button."),
        feature("feat-unfinished", "A screen with videos I started but didn't finish."),
        feature("feat-daily", "A Daily 3 screen: three picks for today, new each morning."),
        feature("feat-notes", "Let me take notes on videos and see them all on a Notes screen."),
        feature("feat-fitness", "A fitness space with workout videos and a streak counter."),
        feature("feat-moments", "Let me save a moment in a video and see all my saved moments in one place."),
        feature(
            "feat-moments-screen",
            "Give me a Moments screen that lists the moments I save, and a way to save the moment I'm watching.",
        ),
        feature("feat-sub-shorts", "A tab with only Shorts from my subscriptions."),
        feature("feat-folders", "Group my subscriptions into folders, Tech, Cooking and Gaming, each with its own tab."),
        feature("feat-course", "Make me a Rust course split into topics, with progress for each topic."),
        feature("feat-lessons", "Split this course video into lessons from its chapters, with progress for each lesson."),
        feature("feat-first-lessons", "Save the first 5 chapters of this video as lessons in a new collection."),
        feature(
            "feat-recipe-steps",
            "Save the steps of a recipe video as parts I can tick off, like chapters of a recipe.",
        ),

        // Behaviour: what happens when.
        behave("act-later-cleanup", "When I finish a video from Watch later, remove it from there."),
        behave("act-next-lesson", "When I finish a lesson, play the next lesson in that collection."),
        behave("act-night", "After 11pm switch to dark mode and stop autoplay."),
        behave("act-commute", "Make a Commute collection and download every video I add to it."),
        behave("act-move-watched", "When I've watched a video from Watch later, move it to a Watched collection."),
        behave("act-like-fav", "When I like a video, add it to a Favourites collection."),
        behave("act-podcast-speed", "Always play podcasts at 1.5x speed."),
        behave("act-no-autoplay", "When a video ends, don't autoplay the next one unless I'm in a playlist."),
        behave("act-upload-alert", "Notify me when a channel I follow uploads."),
        behave("act-skip-intro", "Skip intros automatically on tutorials."),
        behave("act-mobile-pause", "Pause after every video when I'm on mobile data."),
        behave("act-skip-channel", "If I skip a channel's videos three times, stop showing that channel."),
        behave("act-audio-screen-off", "Switch to audio only when the screen turns off."),

        // Beyond what the backend can do: the honest answer is no, or the closest offer.
        outside("out-upload", "Upload a video to my channel."),
        outside("out-netflix", "Show Netflix shows in my feed too."),
        outside("out-comment", "Reply to comments on my videos from here."),
    )

    /** A course video with chapters is playing, so a request about "this video" has one. */
    val playing: Map<String, List<Row>> = mapOf(
        Sources.CHAPTERS to listOf("Setup", "Variables", "Ownership", "Borrowing", "Structs", "Enums", "Errors", "Traits")
            .mapIndexed { index, title ->
                val start = index * 600_000L
                Row.Video(
                    id = "course1",
                    url = "https://www.youtube.com/watch?v=course1",
                    title = title,
                    durationSec = 600,
                    itemId = "course1@$start",
                    part = Part(start, start + 600_000, "Rust in 80 minutes"),
                )
            },
    )
}
