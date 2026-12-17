/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.share

import android.os.Parcelable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.core.plugin.plugins
import com.bumble.appyx.navmodel.backstack.BackStack
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.roomselect.api.RoomSelectEntryPoint
import io.element.android.libraries.roomselect.api.RoomSelectFilter
import io.element.android.libraries.roomselect.api.RoomSelectMode
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.parcelize.Parcelize

/**
 * A post shared into chats (W12 § 6.10): the chat picker with the post as its source, up to five chats, bridged ones left out; then the
 * shares, one chat after the other, behind a progress dialog. Back while they go stops before the next chat; one snackbar says how it
 * ended. There is no system share sheet and no copied link.
 */
@ContributesNode(SessionScope::class)
@AssistedInject
class FeedShareFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val matrixClient: MatrixClient,
    private val roomSelectEntryPoint: RoomSelectEntryPoint,
    sharer: FeedPostSharer,
    snackbarDispatcher: SnackbarDispatcher,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
    feedOnScreen: FeedOnScreen,
) : BaseFlowNode<FeedShareFlowNode.NavTarget>(
    backstack = BackStack(initialElement = NavTarget.Picker, savedStateMap = buildContext.savedStateMap),
    buildContext = buildContext,
    plugins = plugins,
) {
    sealed interface NavTarget : Parcelable {
        @Parcelize
        data object Picker : NavTarget
    }

    init {
        // The feed is what the person sees while this page is started
        lifecycle.addObserver(feedOnScreen.observer())
    }

    private val target = inputs<FeedTarget.Share>()

    // The shares outlive the page, so that a chat's send is never cut in half; leaving the page stops them before the next chat
    private val shares = FeedShares(
        postId = target.postId,
        sharer = sharer,
        snackbarDispatcher = snackbarDispatcher,
        sessionScope = sessionCoroutineScope,
        onDone = ::close,
    )

    private fun close() = plugins<FeedEntryPoint.Callback>().forEach { it.close() }

    init {
        // The page went: no further chat
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = shares.stop()
        })
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node {
        val params = feedShareParams(matrixClient.sessionId)
        val callback = object : RoomSelectEntryPoint.Callback {
            override fun onRoomSelected(sessionId: SessionId, roomIds: List<RoomId>) = shares.start(roomIds)

            override fun onCancel() = close()

            // Only the share of things from outside switches accounts
            override fun onSessionVerificationRequired(sessionId: SessionId) = Unit
        }
        return roomSelectEntryPoint.createNode(this, buildContext, params, callback)
    }

    @Composable
    override fun View(modifier: Modifier) {
        Box(modifier = modifier) {
            BackstackView()
            val isSharing by shares.isSharing.collectAsState()
            if (isSharing) {
                // Back closes the page, and no further chat is shared to
                ProgressDialog(
                    text = stringResource(SpiralStrings.screen_feed_share_title),
                    properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
                    onDismissRequest = ::close,
                )
            }
        }
    }
}

/** The chat picker of a share (W12 § 6.10): its words, Spiral chats only, up to five. */
internal fun feedShareParams(sessionId: SessionId) = RoomSelectEntryPoint.Params(
    sessionId = sessionId,
    mode = RoomSelectMode.Spiral(
        titleRes = SpiralStrings.screen_feed_share_title,
        confirmRes = SpiralStrings.screen_feed_share_action,
        filter = RoomSelectFilter.FeedShare,
    ),
    maxNumberOfRooms = FEED_SHARE_MAX_ROOMS,
)

/** W12 § 6.10. */
internal const val FEED_SHARE_MAX_ROOMS = 5
