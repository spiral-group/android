/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.text.toSpannable
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.androidutils.text.safeLinkify
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.htmlrenderer.api.ui.HtmlMessageContent
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.mediaviewer.impl.util.bgCanvasWithTransparency
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPageData
import io.element.android.libraries.textcomposer.ElementRichTextEditorStyle
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.wysiwyg.compose.EditorStyledText
import kotlinx.collections.immutable.ImmutableList
import timber.log.Timber

/** The longest a caption grows before it scrolls inside itself (W10 § 6.1). */
private val MAX_CAPTION_HEIGHT = 96.dp

/**
 * The bottom of the viewer (W10 § 6.1): the caption, the strip when there is more than one media, and Share · Reply · Forward ·
 * Info. Its height is reported, so that a video's own controls sit above it.
 */
@Composable
internal fun MediaViewerBottomChrome(
    page: MediaViewerPageData?,
    controls: MediaViewerControls,
    thumbnails: ImmutableList<ViewerThumbnail>,
    currentPagerKey: Long?,
    position: MediaViewerPosition?,
    currentUserId: UserId?,
    onThumbnailClick: (ViewerThumbnail) -> Unit,
    onShare: () -> Unit,
    onReply: () -> Unit,
    onForward: () -> Unit,
    onInfo: () -> Unit,
    onHeightChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(bgCanvasWithTransparency)
            .onSizeChanged { onHeightChange(it.height) }
            .navigationBarsPadding()
            .padding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()),
    ) {
        if (page is MediaViewerPageData.MediaViewerData) {
            MediaViewerCaption(page = page, currentUserId = currentUserId)
        }
        if (thumbnails.isNotEmpty()) {
            MediaViewerThumbnailStrip(
                thumbnails = thumbnails,
                currentPagerKey = currentPagerKey,
                count = position?.count ?: thumbnails.size,
                onClick = onThumbnailClick,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        if (page is MediaViewerPageData.MediaViewerData) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChromeButton(
                    icon = CompoundIcons.ShareAndroid(),
                    label = stringResource(CommonStrings.action_share),
                    enabled = controls.share == ControlState.Enabled,
                    tag = MediaViewerTestTags.SHARE,
                    onClick = onShare,
                )
                Spacer(modifier = Modifier.weight(1f))
                if (controls.reply) {
                    ChromeButton(CompoundIcons.Reply(), stringResource(CommonStrings.action_reply), true, MediaViewerTestTags.REPLY, onReply)
                }
                if (controls.forward) {
                    ChromeButton(CompoundIcons.Forward(), stringResource(CommonStrings.action_forward), true, MediaViewerTestTags.FORWARD, onForward)
                }
                Spacer(modifier = Modifier.weight(1f))
                if (controls.info) {
                    ChromeButton(CompoundIcons.Info(), stringResource(CommonStrings.a11y_info), true, MediaViewerTestTags.INFO, onInfo)
                } else {
                    // Keeps Share and the middle where they are on an avatar.
                    Box(modifier = Modifier.size(48.dp))
                }
            }
        }
    }
}

/** A control that waits stays in its place, at 40 %, and takes no tap. */
@Composable
private fun ChromeButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .testTag(tag)
            .alpha(if (enabled) 1f else 0.4f),
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = ElementTheme.colors.iconPrimary)
    }
}

@Composable
private fun MediaViewerCaption(
    page: MediaViewerPageData.MediaViewerData,
    currentUserId: UserId?,
) {
    val caption = page.mediaInfo.caption
    val formattedCaption = page.formattedCaption
    val captionTree = page.captionTree
    if (caption == null && formattedCaption == null && captionTree == null) return
    val textModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = MAX_CAPTION_HEIGHT)
            .verticalScroll(rememberScrollState()),
    ) {
        if (captionTree != null) {
            val uriHandler = LocalUriHandler.current
            HtmlMessageContent(
                node = captionTree,
                modifier = textModifier,
                currentUserId = currentUserId,
                onLinkClick = { url, _ ->
                    runCatchingExceptions { uriHandler.openUri(url) }
                        .onFailure { Timber.w(it, "Failed to open a caption's link") }
                },
            )
        } else {
            val text = remember(caption, formattedCaption) { formattedCaption ?: caption?.safeLinkify()?.toSpannable() }
            if (text != null) {
                CompositionLocalProvider(
                    LocalContentColor provides ElementTheme.colors.textPrimary,
                    LocalTextStyle provides ElementTheme.typography.fontBodyLgRegular,
                ) {
                    EditorStyledText(
                        modifier = textModifier,
                        text = text,
                        style = ElementRichTextEditorStyle.textStyle(fontScale = 1f),
                        releaseOnDetach = false,
                    )
                }
            }
        }
    }
}
