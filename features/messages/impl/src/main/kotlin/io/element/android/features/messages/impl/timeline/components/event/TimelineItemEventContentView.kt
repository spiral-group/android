/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline.components.event

import android.text.SpannedString
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.spiral.ui.BLOCKED_CARD_LEADING // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.ui.SpiralAlbumView // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.ui.SpiralBlockedMediaCard // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.ui.SpiralContentView
import io.element.android.features.messages.impl.timeline.LocalTimelineEventRendererConfig
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.rememberPresenter
import io.element.android.features.messages.impl.timeline.model.event.SpiralContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAttachmentsContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAudioContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEncryptedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemFileContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLegacyCallInviteContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLocationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRtcNotificationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStateContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStickerContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemUnknownContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVideoContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVoiceContent
import io.element.android.features.messages.impl.timeline.model.event.captionOrNull
import io.element.android.features.messages.impl.timeline.model.event.captionTreeOrNull
import io.element.android.features.messages.impl.timeline.model.event.ensureActiveLiveLocation
import io.element.android.features.messages.impl.timeline.model.event.formattedCaptionOrNull
import io.element.android.features.messages.impl.timeline.protection.TimelineProtectionEvent
import io.element.android.features.messages.impl.timeline.protection.TimelineProtectionState
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.components.EqualWidthColumn
import io.element.android.libraries.htmlrenderer.api.DocumentNode
import io.element.android.libraries.htmlrenderer.api.ui.HtmlMessageContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.ui.media.contentvalidation.ContentValidationState
import io.element.android.libraries.matrix.ui.media.contentvalidation.collectOverallState
import io.element.android.libraries.matrix.ui.media.contentvalidation.rememberEventContentValidationState
import io.element.android.libraries.textcomposer.ElementRichTextEditorStyle
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayout
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData
import io.element.android.libraries.voiceplayer.api.VoiceMessageState
import io.element.android.wysiwyg.compose.EditorStyledText
import io.element.android.wysiwyg.link.Link

@Composable
fun TimelineItemEventContentView(
    eventId: EventId?,
    content: TimelineItemEventContent,
    onContentClick: (() -> Unit)?,
    onGalleryItemClick: ((Int) -> Unit),
    timelineProtectionState: TimelineProtectionState,
    onLongClick: (() -> Unit)?,
    onLinkClick: (Link) -> Unit,
    onLinkLongClick: (Link) -> Unit,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
    onContentLayoutChange: (ContentAvoidingLayoutData) -> Unit = {},
) {
    val hideMediaContent = remember(eventId, timelineProtectionState.protectionState) {
        timelineProtectionState.hideMediaContent(eventId)
    }

    val onShowContentClick = remember(timelineProtectionState.eventSink) {
        {
            timelineProtectionState.eventSink(TimelineProtectionEvent.ShowContent(eventId))
        }
    }

    val contentValidationState = rememberEventContentValidationState(eventId = eventId, needsValidation = content.isMedia)
    val overallValidationState by contentValidationState.collectOverallState()
    val needsContentValidationPerItem = remember(content) { content is TimelineItemGalleryContent || content is TimelineItemAttachmentsContent }

    if (eventId != null) {
        ValidateMediaHelper(eventId, content, contentValidationState, eventSink)
    }

    val caption = content.captionOrNull()
    val showCaption = caption != null && content !is TimelineItemStickerContent && content !is TimelineItemVoiceContent
    // If a caption is added, it will be used to get the free space for the overlay, so we don't need to add onContentLayoutChange to the actual content
    val calculatedOnContentLayoutChange = remember(onContentLayoutChange, showCaption) {
        if (showCaption) {
            {}
        } else {
            onContentLayoutChange
        }
    }

    val displayInvalidContent = overallValidationState.isInvalid() && !needsContentValidationPerItem
    val displayContentNotFound = overallValidationState.hasUnrecoverableError() && !needsContentValidationPerItem
    EqualWidthColumn(modifier = modifier) {
        if (displayInvalidContent || displayContentNotFound) {
            // AGENT-PLATFORM: iOS's card in the sender's bubble, blue when own (W3 § 6.1)
            SpiralBlockedMediaCard(
                isNotFound = !displayInvalidContent, // AGENT-PLATFORM
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                onTextLayout = ContentAvoidingLayout.measureLastTextLine(
                    onContentLayoutChange = calculatedOnContentLayoutChange,
                    // AGENT-PLATFORM: the disc, its gap and the horizontal paddings
                    extraWidth = BLOCKED_CARD_LEADING + 24.dp,
                )
            )
        } else {
            val presenterFactories = LocalTimelineItemPresenterFactories.current
            when (content) {
                is TimelineItemEncryptedContent -> TimelineItemEncryptedView(
                    content = content,
                    onContentLayoutChange = calculatedOnContentLayoutChange,
                )
                is TimelineItemRedactedContent -> TimelineItemRedactedView(
                    content = content,
                    onContentLayoutChange = calculatedOnContentLayoutChange,
                )
                is TimelineItemTextBasedContent -> TimelineItemTextView(
                    content = content,
                    onLinkClick = onLinkClick,
                    onLinkLongClick = onLinkLongClick,
                    onContentLayoutChange = calculatedOnContentLayoutChange,
                )
                is TimelineItemUnknownContent -> TimelineItemUnknownView(
                    content = content,
                    onContentLayoutChange = calculatedOnContentLayoutChange,
                )
                is TimelineItemLocationContent -> {
                    TimelineItemLocationView(
                        content = content.ensureActiveLiveLocation(),
                        onStopLiveLocationClick = { eventSink(TimelineEvent.StopLiveLocationShare) },
                    )
                }
                is TimelineItemImageContent -> {
                    TimelineItemImageView(
                        content = content,
                        hideMediaContent = hideMediaContent,
                        onContentClick = onContentClick,
                        onLongClick = onLongClick,
                        onShowContentClick = onShowContentClick,
                        contentValidationState = contentValidationState,
                    )
                }
                is TimelineItemStickerContent -> {
                    TimelineItemStickerView(
                        content = content,
                        hideMediaContent = hideMediaContent,
                        onContentClick = onContentClick,
                        onLongClick = onLongClick,
                        onShowClick = onShowContentClick,
                        contentValidationState = contentValidationState,
                    )
                }
                is TimelineItemVideoContent -> {
                    TimelineItemVideoView(
                        content = content,
                        hideMediaContent = hideMediaContent,
                        onContentClick = onContentClick,
                        onLongClick = onLongClick,
                        onShowContentClick = onShowContentClick,
                        contentValidationState = contentValidationState,
                    )
                }
                is TimelineItemGalleryContent -> SpiralAlbumView( // AGENT-PLATFORM: the album's mosaic (W3 § 8.1)
                    eventId = eventId,
                    content = content,
                    onGalleryItemClick = { index -> onGalleryItemClick(index) },
                    onLongClick = onLongClick,
                )
                is TimelineItemAttachmentsContent -> TimelineItemAttachmentsListView(
                    eventId = eventId,
                    content = content,
                    onGalleryItemClick = { index -> onGalleryItemClick(index) },
                )
                is TimelineItemFileContent -> {
                    TimelineItemFileView(
                        content = content,
                        onContentLayoutChange = calculatedOnContentLayoutChange,
                        contentValidationValue = overallValidationState,
                    )
                }
                is TimelineItemAudioContent -> {
                    TimelineItemAudioView(
                        content = content,
                        onContentLayoutChange = calculatedOnContentLayoutChange,
                        contentValidationValue = overallValidationState,
                    )
                }
                is TimelineItemLegacyCallInviteContent -> TimelineItemLegacyCallInviteView()
                is TimelineItemStateContent -> TimelineItemStateView(
                    content = content,
                )
                is TimelineItemPollContent -> TimelineItemPollView(
                    content = content,
                    eventSink = eventSink,
                )
                is TimelineItemVoiceContent -> {
                    val presenter: Presenter<VoiceMessageState> = presenterFactories.rememberPresenter(content)
                    TimelineItemVoiceView(
                        state = presenter.present(),
                        content = content,
                        onContentLayoutChange = calculatedOnContentLayoutChange,
                        contentValidationValue = overallValidationState,
                    )
                }
                is TimelineItemRtcNotificationContent -> error("This shouldn't be rendered as the content of a bubble")
                is SpiralContent -> SpiralContentView( // AGENT-PLATFORM: Spiral's rows that are bubbles (W3 § 2.1)
                    content = content,
                    itemKey = eventId?.value.orEmpty(),
                    onContentLayoutChange = calculatedOnContentLayoutChange,
                    onLongClick = onLongClick, // AGENT-PLATFORM: a post's «Tap to open» card keeps the bubble's long press
                )
            }
        }

        if (showCaption) {
            val padding = if (displayInvalidContent || displayContentNotFound) {
                PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 0.dp)
            } else {
                when (content) {
                    // AGENT-PLATFORM: under a picture that reaches the bubble's edges, the caption keeps the text's inset (W3 § 6.1)
                    is TimelineItemImageContent,
                    is TimelineItemVideoContent,
                    is TimelineItemGalleryContent -> PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp) // AGENT-PLATFORM
                    is TimelineItemAttachmentsContent -> PaddingValues(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 0.dp)
                    is TimelineItemTextBasedContent,
                    is TimelineItemAudioContent,
                    is TimelineItemFileContent,
                    is TimelineItemStickerContent,
                    is TimelineItemVoiceContent,
                    is TimelineItemEncryptedContent,
                    is TimelineItemLocationContent,
                    is TimelineItemPollContent,
                    is TimelineItemRtcNotificationContent,
                    is TimelineItemStateContent,
                    TimelineItemLegacyCallInviteContent,
                    TimelineItemRedactedContent,
                    is SpiralContent, // AGENT-PLATFORM: as Element's other rows without it
                    TimelineItemUnknownContent -> PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                }
            }
            CaptionView(
                modifier = Modifier.padding(padding),
                caption = caption,
                formattedCaption = content.formattedCaptionOrNull(),
                captionTree = content.captionTreeOrNull(),
                onLinkClick = onLinkClick,
                onLinkLongClick = onLinkLongClick,
                onContentLayoutChange = onContentLayoutChange,
            )
        }
    }
}

@Composable
private fun CaptionView(
    caption: String,
    formattedCaption: CharSequence?,
    captionTree: DocumentNode?,
    onLinkClick: (Link) -> Unit,
    onLinkLongClick: (Link) -> Unit,
    onContentLayoutChange: (ContentAvoidingLayoutData) -> Unit,
    modifier: Modifier = Modifier,
) {
    // When the new timeline event renderer is enabled and the caption has a parsed tree, render it
    // natively with Compose. Otherwise fall back to the legacy rich text editor view below.
    if (LocalTimelineEventRendererConfig.current.isComposeRendererEnabled && captionTree != null) {
        Box(modifier.semantics { contentDescription = caption }) {
            HtmlMessageContent(
                node = captionTree,
                currentUserId = LocalTimelineEventRendererConfig.current.currentUserId,
                onLinkClick = { url, text -> onLinkClick(Link(url = url, text = text)) },
                onLinkLongClick = { url, text -> onLinkLongClick(Link(url = url, text = text)) },
                onContentLayoutChange = { data ->
                    onContentLayoutChange(
                        ContentAvoidingLayoutData(
                            contentWidth = data.contentWidth,
                            contentHeight = data.contentHeight,
                            nonOverlappingContentWidth = data.nonOverlappingContentWidth,
                            nonOverlappingContentHeight = data.nonOverlappingContentHeight,
                        )
                    )
                },
            )
        }
    } else {
        val displayedCaption = if (LocalInspectionMode.current) {
            SpannedString(caption)
        } else {
            formattedCaption ?: SpannedString(caption)
        }
        CompositionLocalProvider(
            LocalContentColor provides ElementTheme.colors.textPrimary,
            LocalTextStyle provides ElementTheme.typography.fontBodyLgRegular
        ) {
            EditorStyledText(
                modifier = modifier,
                text = displayedCaption,
                style = ElementRichTextEditorStyle.textStyle(fontScale = LocalTimelineEventRendererConfig.current.fontScale),
                onLinkClickedListener = onLinkClick,
                onLinkLongClickedListener = onLinkLongClick,
                releaseOnDetach = false,
                onTextLayout = ContentAvoidingLayout.measureLegacyLastTextLine(onContentLayoutChange = onContentLayoutChange),
            )
        }
    }
}

@Composable
private fun ValidateMediaHelper(
    eventId: EventId,
    content: TimelineItemEventContent,
    contentValidationState: ContentValidationState,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
) {
    val mediaSources = when (content) {
        is TimelineItemImageContent -> listOfNotNull(content.thumbnailSource, content.mediaSource)
        is TimelineItemStickerContent -> listOfNotNull(content.thumbnailSource, content.mediaSource)
        is TimelineItemVideoContent -> listOfNotNull(content.thumbnailSource, content.mediaSource)
        is TimelineItemFileContent -> listOfNotNull(content.thumbnailSource, content.mediaSource)
        is TimelineItemAudioContent -> listOf(content.mediaSource)
        is TimelineItemVoiceContent -> listOf(content.mediaSource)
        is TimelineItemGalleryContent -> content.items.flatMap { listOfNotNull(it.thumbnailSource, it.mediaSource) }
        is TimelineItemAttachmentsContent -> content.attachments.flatMap { listOfNotNull(it.thumbnailSource, it.mediaSource) }
        is TimelineItemTextBasedContent,
        is TimelineItemEncryptedContent,
        is TimelineItemLocationContent,
        is TimelineItemPollContent,
        is TimelineItemRtcNotificationContent,
        is TimelineItemStateContent,
        TimelineItemLegacyCallInviteContent,
        TimelineItemRedactedContent,
        is SpiralContent, // AGENT-PLATFORM: as Element's other rows without it
        TimelineItemUnknownContent -> return
    }
    val updatedEventSink by rememberUpdatedState(eventSink)
    LaunchedEffect(eventId, mediaSources) {
        updatedEventSink(TimelineEvent.ValidateMedia(eventId, mediaSources, contentValidationState))
    }
}
