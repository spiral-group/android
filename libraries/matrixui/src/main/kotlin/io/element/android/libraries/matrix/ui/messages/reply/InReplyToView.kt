/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.ui.messages.reply

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember // AGENT-PLATFORM
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color // AGENT-PLATFORM
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection // AGENT-PLATFORM
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.core.extensions.toSafeLength
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.icons.CompoundDrawables
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.getDisambiguatedDisplayName
import io.element.android.libraries.matrix.ui.components.AttachmentThumbnail
import io.element.android.libraries.matrix.ui.media.contentvalidation.ContentErrorView
import io.element.android.libraries.matrix.ui.media.contentvalidation.ContentValidationValue
import io.element.android.libraries.matrix.ui.media.contentvalidation.InvalidContentView
import io.element.android.libraries.matrix.ui.media.contentvalidation.NotFoundContentView
import io.element.android.libraries.matrix.ui.messages.sender.SenderName
import io.element.android.libraries.matrix.ui.messages.sender.SenderNameMode
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.text.detect // AGENT-PLATFORM

/**
 * https://www.figma.com/design/G1xy0HDZKJf5TCRFmKb5d5/Compound-Android-Components?node-id=2019-6286
 */
@Composable
fun InReplyToView(
    inReplyTo: InReplyToDetails,
    hideImage: Boolean,
    contentValidationValue: ContentValidationValue,
    modifier: Modifier = Modifier,
    maxLines: Int = 2,
    senderNameColor: Color = Color.Unspecified, // AGENT-PLATFORM: the quoted sender's hue (W3 § 6.3)
) {
    when (inReplyTo) {
        is InReplyToDetails.Ready -> when (contentValidationValue) {
            ContentValidationValue.Valid -> ReplyToReadyContent(
                senderId = inReplyTo.senderId,
                senderProfile = inReplyTo.senderProfile,
                metadata = inReplyTo.metadata(hideImage),
                maxLines = maxLines,
                modifier = modifier,
                senderNameColor = senderNameColor, // AGENT-PLATFORM
            )
            ContentValidationValue.Invalid -> ReplyToInvalidContent(modifier = modifier)
            is ContentValidationValue.UnrecoverableError -> ReplyToNotFoundContent(modifier = modifier)
            ContentValidationValue.Loading,
            ContentValidationValue.Unknown -> ReplyToLoadingContent(modifier = modifier)
        }
        is InReplyToDetails.Error ->
            ReplyToErrorContent(modifier = modifier)
        is InReplyToDetails.Loading ->
            ReplyToLoadingContent(modifier = modifier)
    }
}

@Composable
private fun ReplyToReadyContent(
    senderId: UserId,
    senderProfile: ProfileDetails,
    metadata: InReplyToMetadata?,
    maxLines: Int,
    modifier: Modifier = Modifier,
    senderNameColor: Color = Color.Unspecified, // AGENT-PLATFORM
) {
    val paddings = if (metadata is InReplyToMetadata.Thumbnail) {
        PaddingValues(end = 8.dp)
    } else {
        PaddingValues(horizontal = 8.dp)
    }
    Row(
        modifier
            .background(ElementTheme.colors.bgCanvasDefault)
            .padding(paddings)
    ) {
        if (metadata is InReplyToMetadata.Thumbnail) {
            AttachmentThumbnail(
                info = metadata.attachmentThumbnailInfo,
                backgroundColor = ElementTheme.colors.bgSubtlePrimary,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(4.dp))
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        val a11InReplyToText = stringResource(CommonStrings.common_in_reply_to, senderProfile.getDisambiguatedDisplayName(senderId))
        Column(
            modifier = Modifier.semantics(mergeDescendants = false) { isTraversalGroup = true },
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            SenderName(
                senderId = senderId,
                senderProfile = senderProfile,
                senderNameMode = SenderNameMode.Reply,
                mainColor = senderNameColor, // AGENT-PLATFORM
                modifier = Modifier.semantics {
                    contentDescription = a11InReplyToText
                    isTraversalGroup = true
                    traversalIndex = 1f
                },
            )
            ReplyToContentText(metadata, maxLines)
        }
    }
}

// AGENT-PLATFORM: the loaded quote's own lines, the sender's and one of text, so that nothing jumps when it arrives, at any text size
// (the operator's rule: placeholders at their final size)
@Composable
private fun ReplyToLoadingContent(
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .background(ElementTheme.colors.bgCanvasDefault)
            .padding(horizontal = 8.dp)
    ) {
        // AGENT-PLATFORM: the sender's line, then one of text
        Column {
            PlaceholderLine(style = ElementTheme.typography.fontBodySmMedium, width = 80.dp, height = 12.dp)
            PlaceholderLine(style = ElementTheme.typography.fontBodyMdRegular, width = 140.dp, height = 14.dp)
        }
    }
}

// AGENT-PLATFORM: a line of [style]'s height with a placeholder in it
@Composable
private fun PlaceholderLine(style: TextStyle, width: Dp, height: Dp) {
    Box(contentAlignment = Alignment.CenterStart) {
        Text(text = " ", style = style, maxLines = 1, modifier = Modifier.alpha(0f).clearAndSetSemantics {})
        PlaceholderAtom(width = width, height = height)
    }
}

@Composable
private fun ReplyToErrorContent(
    modifier: Modifier = Modifier,
) {
    ContentErrorView(
        title = stringResource(CommonStrings.error_message_not_found),
        message = null,
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 4.dp, horizontal = 8.dp),
        onTextLayout = null,
    )
}

@Composable
private fun ReplyToContentText(
    metadata: InReplyToMetadata?,
    maxLines: Int,
) {
    val text = when (metadata) {
        InReplyToMetadata.Redacted -> stringResource(id = CommonStrings.common_message_removed)
        InReplyToMetadata.UnableToDecrypt -> stringResource(id = CommonStrings.common_waiting_for_decryption_key)
        // Add a limit to the text length to avoid a crash in Compose
        is InReplyToMetadata.Text -> metadata.text.toSafeLength()
        // Add a limit to the text length to avoid a crash in Compose
        is InReplyToMetadata.Thumbnail -> metadata.text.toSafeLength()
        null -> ""
    }
    val iconResourceId = when (metadata) {
        InReplyToMetadata.Redacted -> CompoundDrawables.ic_compound_delete
        InReplyToMetadata.UnableToDecrypt -> CompoundDrawables.ic_compound_time
        null,
        is InReplyToMetadata.Text,
        is InReplyToMetadata.Thumbnail -> null
    }
    val fontStyle = when (metadata) {
        is InReplyToMetadata.Informative -> FontStyle.Italic
        null,
        is InReplyToMetadata.Text,
        is InReplyToMetadata.Thumbnail -> FontStyle.Normal
    }
    Row(
        modifier = Modifier.semantics(mergeDescendants = false) {
            isTraversalGroup = true
            traversalIndex = -1f
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconResourceId != null) {
            Icon(
                resourceId = iconResourceId,
                tint = ElementTheme.colors.iconSecondary,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        // AGENT-PLATFORM: the quoted text runs the way it is written, detected as a bubble's text is, not the screen's way
        val textDirection = remember(text) { TextDirection.detect(text) }
        Text(
            text = text,
            style = ElementTheme.typography.fontBodyMdRegular.copy(textDirection = textDirection), // AGENT-PLATFORM
            fontStyle = fontStyle,
            textAlign = TextAlign.Start,
            color = ElementTheme.colors.textSecondary,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReplyToInvalidContent(
    modifier: Modifier = Modifier
) {
    InvalidContentView(
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 4.dp, horizontal = 8.dp),
        onTextLayout = null,
    )
}

@Composable
private fun ReplyToNotFoundContent(
    modifier: Modifier = Modifier
) {
    NotFoundContentView(
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 4.dp, horizontal = 8.dp),
        onTextLayout = null,
    )
}

@PreviewsDayNight
@Composable
internal fun InReplyToViewPreview(@PreviewParameter(provider = InReplyToDetailsPreviewParam::class) inReplyTo: InReplyToDetails) = ElementPreview {
    InReplyToView(
        inReplyTo = inReplyTo,
        hideImage = false,
        contentValidationValue = ContentValidationValue.Valid,
    )
}

@PreviewsDayNight
@Composable
internal fun ReplyToInvalidContentPreview() {
    ElementPreview {
        ReplyToInvalidContent(modifier = Modifier.padding(10.dp))
    }
}

@PreviewsDayNight
@Composable
internal fun ReplyToNotFoundContentPreview() {
    ElementPreview {
        ReplyToNotFoundContent(modifier = Modifier.padding(10.dp))
    }
}
