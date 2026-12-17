/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.media

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.mediaupload.api.MediaUploadInfo
import io.element.android.libraries.mediaupload.test.FakeMediaSender
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File

/** Scoped check: what follows an item that went (the preview's own bookkeeping) can fail; the send goes on and stays a success. */
class OutgoingMediaTest {
    @Test
    fun `a failure after an item went stops neither the send nor the rest`() = runTest {
        var sends = 0
        val outgoing = OutgoingMedia(
            FakeMediaSender(sendPreProcessedMediaResult = {
                sends++
                Result.success(Unit)
            })
        )
        val items = listOf("a.pdf", "b.pdf", "c.pdf").map { MediaUploadInfo.AnyFile(File(it), FileInfo("application/pdf", 1, null, null)) }

        val failure = outgoing.send(items, caption = null, inReplyToEventId = null) { error("the screen's state couldn't change") }

        assertThat(failure).isNull()
        assertThat(sends).isEqualTo(3)
    }
}
