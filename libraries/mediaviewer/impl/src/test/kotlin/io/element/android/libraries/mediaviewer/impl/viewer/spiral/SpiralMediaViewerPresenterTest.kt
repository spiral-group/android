/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import android.net.Uri
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.AN_EVENT_ID_2
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.powerlevels.FakeRoomPermissions
import io.element.android.libraries.mediaviewer.api.MediaViewerEntryPoint
import io.element.android.libraries.mediaviewer.api.anImageMediaInfo
import io.element.android.libraries.mediaviewer.api.local.LocalMedia
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerState
import io.element.android.libraries.mediaviewer.impl.viewer.aMediaViewerPageData
import io.element.android.libraries.mediaviewer.impl.viewer.aMediaViewerPageDataLoading
import io.element.android.libraries.mediaviewer.impl.viewer.aMediaViewerState
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.awaitLastSequentialItem
import io.element.android.tests.testutils.test
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class SpiralMediaViewerPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val downloaded = AsyncData.Success(LocalMedia(mockk<Uri>(), anImageMediaInfo()))

    private class RecordingCallback(override val canReply: Boolean = true) : MediaViewerEntryPoint.Callback {
        val replies = mutableListOf<EventId>()
        override fun onDone() = Unit
        override fun viewInTimeline(eventId: EventId) = Unit
        override fun forwardEvent(eventId: EventId) = Unit
        override fun reply(eventId: EventId) {
            replies += eventId
        }
    }

    private fun room(
        canRedactOwn: Boolean = false,
        canRedactOther: Boolean = false,
        canSendMessage: Boolean = true,
    ) = FakeJoinedRoom(
        baseRoom = FakeBaseRoom(
            roomPermissions = FakeRoomPermissions(
                canRedactOwn = canRedactOwn,
                canRedactOther = canRedactOther,
                canSendMessage = { canSendMessage },
            ),
        ),
    )

    private fun presenter(
        viewer: MediaViewerState,
        room: FakeJoinedRoom = room(),
        callback: MediaViewerEntryPoint.Callback = RecordingCallback(),
        isAvatar: Boolean = false,
    ) = SpiralMediaViewerPresenter(
        viewerPresenter = Presenter { viewer },
        isAvatar = isAvatar,
        callback = callback,
        openedMediaSource = null,
        room = room,
    )

    private fun ownPicture(eventId: EventId? = AN_EVENT_ID, pagerKey: Long = 0L) = aMediaViewerPageData(
        downloadedMedia = downloaded,
        mediaInfo = anImageMediaInfo(senderId = A_SESSION_ID),
        eventId = eventId,
        pagerKey = pagerKey,
    )

    @Test
    fun `the room's permissions decide Delete before Info is opened`() = runTest {
        presenter(aMediaViewerState(listOf(ownPicture())), room = room(canRedactOwn = true)).test {
            val state = awaitLastSequentialItem()
            assertThat(state.controls.more).containsExactly(MoreAction.ViewInChat, MoreAction.Save, MoreAction.Delete).inOrder()
        }
        presenter(aMediaViewerState(listOf(ownPicture())), room = room(canRedactOwn = false)).test {
            assertThat(awaitLastSequentialItem().controls.more).doesNotContain(MoreAction.Delete)
        }
        val othersPicture = aMediaViewerPageData(downloadedMedia = downloaded, mediaInfo = anImageMediaInfo(senderId = A_USER_ID_2), eventId = AN_EVENT_ID)
        presenter(aMediaViewerState(listOf(othersPicture)), room = room(canRedactOwn = true, canRedactOther = false)).test {
            assertThat(awaitLastSequentialItem().controls.more).doesNotContain(MoreAction.Delete)
        }
    }

    @Test
    fun `reply asks the composer behind the viewer once, for the page on screen`() = runTest {
        val callback = RecordingCallback()
        val pages = listOf(ownPicture(AN_EVENT_ID_2, pagerKey = 1), ownPicture(AN_EVENT_ID, pagerKey = 0))
        presenter(aMediaViewerState(pages, currentIndex = 1), callback = callback).test {
            val state = awaitLastSequentialItem()
            assertThat(state.controls.reply).isTrue()
            state.eventSink(SpiralMediaViewerEvent.Reply(AN_EVENT_ID))
            assertThat(callback.replies).containsExactly(AN_EVENT_ID)
        }
    }

    @Test
    fun `no reply without a composer behind, or where the person may not send`() = runTest {
        val noComposer = RecordingCallback(canReply = false)
        presenter(aMediaViewerState(listOf(ownPicture())), callback = noComposer).test {
            val state = awaitLastSequentialItem()
            assertThat(state.controls.reply).isFalse()
            state.eventSink(SpiralMediaViewerEvent.Reply(AN_EVENT_ID))
            assertThat(noComposer.replies).isEmpty()
        }
        presenter(aMediaViewerState(listOf(ownPicture())), room = room(canSendMessage = false)).test {
            assertThat(awaitLastSequentialItem().controls.reply).isFalse()
        }
    }

    @Test
    fun `share waits until the file is downloaded`() = runTest {
        val notYet = aMediaViewerPageData(downloadedMedia = AsyncData.Loading(), eventId = AN_EVENT_ID)
        presenter(aMediaViewerState(listOf(notYet))).test {
            val state = awaitLastSequentialItem()
            assertThat(state.controls.share).isEqualTo(ControlState.Waiting)
            assertThat(state.controls.canSave).isFalse()
        }
    }

    @Test
    fun `position and strip count media oldest first, without the loaders`() = runTest {
        val pages = listOf(
            aMediaViewerPageDataLoading(),
            ownPicture(AN_EVENT_ID_2, pagerKey = 2),
            ownPicture(AN_EVENT_ID, pagerKey = 1).copy(thumbnailSource = MediaSource("thumb")),
            aMediaViewerPageDataLoading(),
        )
        presenter(aMediaViewerState(pages, currentIndex = 2)).test {
            val state = awaitLastSequentialItem()
            assertThat(state.position).isEqualTo(MediaViewerPosition(1, 2))
            assertThat(state.thumbnails.map { it.pagerKey }).containsExactly(1L, 2L).inOrder()
            assertThat(state.thumbnails.map { it.index }).containsExactly(2, 1).inOrder()
            assertThat(state.thumbnails.first().source).isEqualTo(MediaSource("thumb"))
        }
    }

    @Test
    fun `one media has no strip, and a loading page no position nor controls`() = runTest {
        presenter(aMediaViewerState(listOf(ownPicture()))).test {
            assertThat(awaitLastSequentialItem().thumbnails).isEmpty()
        }
        presenter(aMediaViewerState(listOf(aMediaViewerPageDataLoading(), ownPicture()), currentIndex = 0)).test {
            val state = awaitLastSequentialItem()
            assertThat(state.position).isNull()
            assertThat(state.controls).isEqualTo(MediaViewerControls.NONE)
        }
    }

    @Test
    fun `an avatar has no strip and no position`() = runTest {
        val pages = listOf(ownPicture(pagerKey = 1), ownPicture(pagerKey = 0))
        presenter(aMediaViewerState(pages, canShowInfo = false), isAvatar = true).test {
            val state = awaitLastSequentialItem()
            assertThat(state.thumbnails).isEmpty()
            assertThat(state.position).isNull()
            assertThat(state.controls.more).containsExactly(MoreAction.Save)
        }
    }

    @Test
    fun `an avatar's name is the screen's heading, an unnamed one is still a heading, and the chat's media has none`() = runTest {
        fun avatar(name: String) = aMediaViewerPageData(downloadedMedia = downloaded, mediaInfo = anImageMediaInfo(senderId = null).copy(filename = name))
        presenter(aMediaViewerState(listOf(avatar("Alice")), canShowInfo = false), isAvatar = true).test {
            assertThat(awaitLastSequentialItem().avatarHeading).isEqualTo(AvatarHeading.Named("Alice"))
        }
        for (blank in listOf("", "   ")) {
            presenter(aMediaViewerState(listOf(avatar(blank)), canShowInfo = false), isAvatar = true).test {
                assertWithMessage("name «$blank»").that(awaitLastSequentialItem().avatarHeading).isEqualTo(AvatarHeading.Unnamed)
            }
        }
        presenter(aMediaViewerState(listOf(ownPicture()))).test {
            assertThat(awaitLastSequentialItem().avatarHeading).isNull()
        }
    }
}
