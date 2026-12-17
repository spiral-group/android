/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.share.impl

import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import io.element.android.features.share.api.ShareIntentData
import io.element.android.features.share.api.UriToShare
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.matrix.test.A_MESSAGE
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.FakeRoomLeaveWork
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.mediaupload.api.MediaOptimizationConfigProviderFactory
import io.element.android.libraries.mediaupload.test.FakeMediaOptimizationConfigProvider
import io.element.android.libraries.mediaupload.test.FakeMediaSender
import io.element.android.services.appnavstate.impl.DefaultActiveRoomsHolder
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Security baseline F4: the share sends only the files whose opened file lies outside our private storage. */
class SpiralShareDataSenderGuardTest : RobolectricTest() {
    private val private = UriToShare("content://com.other.app.provider/ours".toUri(), MimeTypes.Jpeg)
    private val other = UriToShare("content://media/external/images/media/1".toUri(), MimeTypes.Jpeg)

    @Test
    fun `of one private and one other file only the other is sent`() = runTest {
        val sendMedia = lambdaRecorder<Result<Unit>> { Result.success(Unit) }
        val checked = mutableListOf<List<UriToShare>>()
        val result = sender(
            sendMedia = { sendMedia() },
            guard = { files ->
                checked += files
                SharedFilesCheck(files - private, withheld = false)
            },
        ).send(aClient(), ShareIntentData.Uris(text = A_MESSAGE, uris = listOf(private, other)), listOf(A_ROOM_ID))
        assertThat(result.isSuccess).isTrue()
        assertThat(checked).containsExactly(listOf(private, other))
        sendMedia.assertions().isCalledOnce()
    }

    @Test
    fun `with every file refused nothing is sent and the share fails`() = runTest {
        val sendMedia = lambdaRecorder<Result<Unit>> { Result.success(Unit) }
        val result = sender(
            sendMedia = { sendMedia() },
            guard = { SharedFilesCheck(emptyList(), withheld = false) },
        ).send(aClient(), ShareIntentData.Uris(text = A_MESSAGE, uris = listOf(private)), listOf(A_ROOM_ID))
        assertThat(result.isFailure).isTrue()
        sendMedia.assertions().isNeverCalled()
    }

    @Test
    fun `a file withheld because its place can't be told, the rest is sent and the share fails`() = runTest {
        val sendMedia = lambdaRecorder<Result<Unit>> { Result.success(Unit) }
        val result = sender(
            sendMedia = { sendMedia() },
            guard = { SharedFilesCheck(listOf(other), withheld = true) },
        ).send(aClient(), ShareIntentData.Uris(text = A_MESSAGE, uris = listOf(private, other)), listOf(A_ROOM_ID))
        assertThat(result.isFailure).isTrue()
        sendMedia.assertions().isCalledOnce()
    }

    private fun aClient() = FakeMatrixClient().apply {
        givenGetRoomResult(A_ROOM_ID, FakeJoinedRoom(liveTimeline = FakeTimeline()))
    }

    private fun sender(sendMedia: () -> Result<Unit>, guard: SpiralSharedFileGuard) = DefaultShareDataSender(
        mediaSenderRoomFactory = { _, _ -> FakeMediaSender(sendMediaResult = sendMedia) },
        mediaOptimizationConfigProviderFactory = MediaOptimizationConfigProviderFactory { FakeMediaOptimizationConfigProvider() },
        activeRoomsHolder = DefaultActiveRoomsHolder(),
        onSharedData = {},
        roomLeaveWork = FakeRoomLeaveWork(),
        sharedFileGuard = guard,
    )
}
