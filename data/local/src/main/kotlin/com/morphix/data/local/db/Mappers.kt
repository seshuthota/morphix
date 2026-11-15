package com.morphix.data.local.db

import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.Subscription
import com.morphix.core.model.VideoItem

fun SubscriptionEntity.toModel(): Subscription = Subscription(
    channelId = channelId,
    url = url,
    name = name,
    avatarUrl = avatarUrl,
    subscribedAt = subscribedAt,
)

fun WatchHistoryEntity.toModel(): HistoryEntry = HistoryEntry(
    videoId = videoId,
    title = title,
    channelName = channelName,
    channelUrl = channelUrl,
    thumbnailUrl = thumbnailUrl,
    durationMs = durationMs,
    positionMs = positionMs,
    lastWatchedAt = lastWatchedAt,
    completedAt = completedAt,
)

fun FeedItemEntity.toVideo(): VideoItem = VideoItem(
    id = videoId,
    url = url,
    title = title,
    channelId = channelId,
    channelName = channelName,
    channelUrl = channelUrl,
    channelAvatarUrl = channelAvatarUrl,
    thumbnailUrl = thumbnailUrl,
    durationSec = durationSec,
    uploadedAt = uploadedAt,
    viewCount = viewCount,
    isShort = isShort,
    isLive = isLive,
)

fun VideoEntity.toVideo(): VideoItem = VideoItem(
    id = id,
    url = url,
    title = title,
    channelId = channelId,
    channelName = channelName,
    channelUrl = channelUrl,
    channelAvatarUrl = channelAvatarUrl,
    thumbnailUrl = thumbnailUrl,
    durationSec = durationSec,
    uploadedAt = uploadedAt,
    viewCount = viewCount,
    isShort = isShort,
    isLive = isLive,
)

fun VideoItem.toEntity(updatedAt: Long): VideoEntity = VideoEntity(
    id = id,
    url = url,
    title = title,
    channelId = channelId,
    channelName = channelName,
    channelUrl = channelUrl,
    channelAvatarUrl = channelAvatarUrl,
    thumbnailUrl = thumbnailUrl,
    durationSec = durationSec,
    uploadedAt = uploadedAt,
    viewCount = viewCount,
    isShort = isShort,
    isLive = isLive,
    updatedAt = updatedAt,
)
