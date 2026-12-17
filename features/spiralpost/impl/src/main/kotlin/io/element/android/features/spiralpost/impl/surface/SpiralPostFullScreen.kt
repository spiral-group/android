/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.spiral.SpiralTryBanner
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private const val LOADING_MARK_AFTER_MS = 300

/**
 * A post full screen (W9 § 4.8, iOS `SpiralAppExpandedView`): a page over the whole timeline screen, not a draggable sheet (W9 § 13.3), so a
 * stroke inside the post can never drag it away; ✕ closes it ([onClose]), Back the timeline does. The header names the post's sender,
 * never the post's own title: a post that draws a sign-in page in here is still plainly a post from them, and the shield line under it
 * stays while it is open.
 * The post ([post]) fills the whole area between them, above the navigation bar: that area is what the app is told it has. [over] is
 * drawn above it all, within the viewer's keyboard reach.
 * [rehearsalTitle]: a catalogue template tried before it is sent (I7 § 1.4, iOS `SpiralAppViewerChrome` with no author), our own code
 * that nobody sent: the header is the template's title alone, and «Try it — nothing is sent» takes the shield line's place.
 */
@Composable
internal fun SpiralPostFullScreen(
    sender: AvatarData,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    rehearsalTitle: String? = null,
    over: @Composable () -> Unit = {},
    post: @Composable (Modifier) -> Unit,
) {
    // Back is the timeline's (DefaultSpiralPostTimeline): a callback of its own here would sit above the keyboard's, and close the viewer
    // with the keyboard a field of the post holds
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    val ownFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // The composer under it keeps no focus and no keyboard: nothing typed here may land in the room, nor hide the shield line. The
        // room's composer is a View (an EditText in an AndroidView), which Compose's focus doesn't govern: its focus goes by hand
        view.findFocus()?.clearFocus()
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        view.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(view.windowToken, 0)
        // The viewer holds the focus itself, also in touch mode, and keeps it: a key or Tab finds nothing outside it
        ownFocus.requestFocus()
    }
    // Room code asking for a View's focus while the viewer is open (the composer's) doesn't keep it; the post's own window does, so a field
    // in the post takes the keyboard (AD68 (1))
    DisposableEffect(view) {
        val takeBack = ViewTreeObserver.OnGlobalFocusChangeListener { _, focused ->
            if (focused != null && focused !== view && !focused.isInPost()) {
                focused.clearFocus()
                ownFocus.requestFocus()
            }
        }
        view.viewTreeObserver.addOnGlobalFocusChangeListener(takeBack)
        onDispose { view.viewTreeObserver.removeOnGlobalFocusChangeListener(takeBack) }
    }
    // A focused button of [over] that goes (the line's close, used from the keyboard) takes the focus with it: the window then has none
    // and the keyboard can do nothing but Back (seen on the emulator). The viewer takes it back, unless it is still within it
    val isGroupFocused = remember { mutableStateOf(false) }
    var overLosses by remember { mutableIntStateOf(0) }
    LaunchedEffect(overLosses) {
        if (overLosses > 0 && !isGroupFocused.value) ownFocus.requestFocus()
    }
    val paneTitle = stringResource(SpiralStrings.spiral_app_viewer_subtitle)
    // The viewer and what is over it are one focus group, which a key or Tab never leaves: Tab goes from the post and ✕ on into [over]
    // (the room's line about refused moves, its «Review» and close) and round again, Shift+Tab back
    Box(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(ownFocus)
            .onFocusChanged { isGroupFocused.value = it.hasFocus }
            .focusProperties { onExit = { cancelFocusChange() } }
            .onKeyEvent { viewerKey(it, focusManager::moveFocus, onClose) }
            .focusGroup()
            .focusable(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ElementTheme.colors.bgCanvasDefault)
                // It covers the screen in the same window: no touch on it reaches what lies under it
                .pointerInput(Unit) {}
                // A screen reader hears that a pane opened (TalkBack announces the pane; Compose has no way to place its focus)
                .semantics { this.paneTitle = paneTitle }
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime)),
        ) {
            if (rehearsalTitle != null) RehearsalHeader(rehearsalTitle, onClose) else Header(sender, onClose)
            post(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(ElementTheme.colors.bgSubtleSecondary)
            )
            if (rehearsalTitle != null) {
                SpiralTryBanner(Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp, vertical = 8.dp))
            } else {
                Footer()
            }
        }
        var wasOverFocused by remember { mutableStateOf(false) }
        Box(
            Modifier
                .onFocusChanged {
                    if (wasOverFocused && !it.hasFocus) overLosses++
                    wasOverFocused = it.hasFocus
                }
                .focusGroup()
        ) {
            over()
        }
    }
}

/**
 * What a timeline draws over its screen (W9 § 4.8): [over] (the room's line about refused moves) always, and while [isOpen] the viewer
 * ([viewer]), which then holds [over] inside its own focus, so a keyboard reaches it. [over] is the same content open or not: a line up
 * as a post opens or closes moves with it and isn't put up again.
 */
@Composable
internal fun SpiralPostViewerLayer(isOpen: Boolean, over: @Composable () -> Unit, viewer: @Composable (over: @Composable () -> Unit) -> Unit) {
    val currentOver by rememberUpdatedState(over)
    val moving = remember { movableContentOf { currentOver() } }
    if (isOpen) viewer(moving) else moving()
}

@Composable
private fun Header(sender: AvatarData, onClose: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Avatar(avatarData = sender, avatarType = AvatarType.User)
        Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(
                text = sender.name ?: sender.id,
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(SpiralStrings.spiral_app_viewer_subtitle),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onClose) {
            Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
        }
    }
}

/** A template tried from the catalogue: its title, and ✕. */
@Composable
private fun RehearsalHeader(title: String, onClose: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Text(
            text = title,
            style = ElementTheme.typography.fontBodyLgMedium,
            color = ElementTheme.colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        IconButton(onClick = onClose) {
            Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
        }
    }
}

/** «Never enter a password or a code here.», with a shield, while the post is open (M2). */
@Composable
private fun Footer() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Icon(
            imageVector = CompoundIcons.Shield(),
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(SpiralStrings.spiral_app_viewer_banner),
            style = ElementTheme.typography.fontBodyXsRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * A key that reached the viewer: the phone's own (volume, media, camera) and Back go to the window; Escape closes it ([onClose]: an
 * injected or virtual keyboard's Escape gets no Back fallback from the system, seen on the emulator); Tab and the arrows move the focus
 * within the viewer, so a keyboard reaches ✕; everything else ends here. A Tab left unhandled would have the window move the focus
 * to the room's composer, which is a View that Compose's focus doesn't govern.
 */
internal fun viewerKey(event: KeyEvent, moveFocus: (FocusDirection) -> Boolean, onClose: () -> Unit): Boolean {
    if (event.nativeKeyEvent.isSystem || event.key == Key.Back) return false
    if (event.type == KeyEventType.KeyUp && event.key == Key.Escape) onClose()
    if (event.type == KeyEventType.KeyDown) {
        when (event.key) {
            Key.Tab -> moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
            Key.DirectionUp -> moveFocus(FocusDirection.Up)
            Key.DirectionDown -> moveFocus(FocusDirection.Down)
            Key.DirectionLeft -> moveFocus(FocusDirection.Left)
            Key.DirectionRight -> moveFocus(FocusDirection.Right)
        }
    }
    return true
}

/** The sender as the viewer's header draws them, at the timeline's sender size. */
internal fun viewerSender(id: String, name: String?, avatarUrl: String?) = AvatarData(id = id, name = name, url = avatarUrl, size = AvatarSize.TimelineSender)

/**
 * The disc in a running post's top end corner that opens it full screen (W9 § 4.8, iOS `SpiralAppExpandButton`): 32 dp, on the canvas's
 * colour with a quiet outline, so it reads over whatever the app drew, in a 48 dp target.
 */
@Composable
internal fun SpiralPostExpandDisc(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(SpiralStrings.spiral_app_open_full_screen)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            // Its label once: the disc's own, not again as the click's
            .semantics { contentDescription = label },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .background(ElementTheme.colors.bgCanvasDefault, CircleShape)
                .border(1.dp, ElementTheme.colors.borderInteractiveSecondary, CircleShape),
        ) {
            Icon(
                imageVector = CompoundIcons.Expand(),
                contentDescription = null,
                tint = ElementTheme.colors.iconPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** A spinner, only once the move has taken 300 ms (W9 § 4.3): a quick one shows none. */
@Composable
internal fun SpiralPostLateMark(modifier: Modifier = Modifier) {
    // A preview has no time passing: it shows the mark as it is once late
    val isPreview = LocalInspectionMode.current
    var isLate by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        delay(LOADING_MARK_AFTER_MS.milliseconds)
        isLate = true
    }
    if (isLate) CircularProgressIndicator(strokeWidth = 2.dp, modifier = modifier.size(24.dp))
}

/**
 * Whether this view is the open post's own (its window's `SurfaceView`, inside the viewer): a row's under the viewer keeps no focus. A
 * post's view exists only where posts play.
 */
private fun View.isInPost(): Boolean = Build.VERSION.SDK_INT >= SpiralPostPlay.MIN_SDK &&
    generateSequence(this) { it.parent as? View }.any { it is SpiralPostRowView && it.isViewer }
