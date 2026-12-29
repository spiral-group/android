/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralaccount.api.phoneLinkEndText
import io.element.android.libraries.designsystem.components.button.ButtonVisuals
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.Snackbar
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay

/** As long as iPhone's; longer for whoever asked the system for more time. */
internal const val NOTICE_MILLIS = 7_000L

/**
 * Says how a link nobody here asked for ended, over whatever is on the screen, and goes by itself. Not a toast: the system cuts one after two
 * lines, and these are longer. The time runs only while the app is in front.
 */
@Composable
fun SpiralPhoneLinkNotice(route: SpiralPhoneLinkRoute, modifier: Modifier = Modifier) {
    val notice by route.notice.collectAsState()
    PhoneLinkNoticeOver(notice, onDismiss = route::onNoticeGone, modifier = modifier)
}

@Composable
internal fun PhoneLinkNoticeOver(notice: PhoneLinkNotice?, onDismiss: (PhoneLinkNotice) -> Unit, modifier: Modifier = Modifier) {
    AnimatedContent(
        targetState = notice,
        modifier = modifier,
        transitionSpec = { fadeIn() togetherWith fadeOut() using null },
        contentAlignment = Alignment.BottomCenter,
        label = "phone link notice",
    ) { shown ->
        if (shown != null) PhoneLinkNoticeView(shown.end, onDismiss = { onDismiss(shown) })
    }
}

@Composable
private fun PhoneLinkNoticeView(end: PhoneLinkEnd, onDismiss: () -> Unit) {
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val accessibilityManager = LocalAccessibilityManager.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        val time = accessibilityManager?.calculateRecommendedTimeoutMillis(NOTICE_MILLIS, containsText = true, containsControls = true) ?: NOTICE_MILLIS
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(time)
            latestOnDismiss()
        }
    }
    Box(
        modifier = Modifier
            .navigationBarsPadding()
            .imePadding()
            .padding(16.dp),
    ) {
        Snackbar(
            message = stringResource(phoneLinkEndText(end)),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            dismissAction = ButtonVisuals.Icon(
                iconSource = IconSource.Vector(CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close)),
                action = onDismiss,
            ),
        )
    }
}

@PreviewsDayNight
@Composable
internal fun PhoneLinkNoticeViewPreview() = ElementPreview {
    PhoneLinkNoticeView(PhoneLinkEnd.OtherAccount, onDismiss = {})
}
