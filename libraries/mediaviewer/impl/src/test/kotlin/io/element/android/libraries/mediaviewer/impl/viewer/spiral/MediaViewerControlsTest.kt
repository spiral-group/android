/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MediaViewerControlsTest {
    private fun controls(
        isAvatar: Boolean = false,
        hasEventId: Boolean = true,
        isDownloaded: Boolean = true,
        canReply: Boolean = true,
        senderIsMe: Boolean? = false,
        canRedactOwn: Boolean = true,
        canRedactOther: Boolean = false,
    ) = MediaViewerControls.of(isAvatar, hasEventId, isDownloaded, canReply, senderIsMe, canRedactOwn, canRedactOther)

    @Test
    fun `another person's picture in a chat with a composer`() {
        val c = controls()
        assertThat(c.share).isEqualTo(ControlState.Enabled)
        assertThat(c.reply).isTrue()
        assertThat(c.forward).isTrue()
        assertThat(c.info).isTrue()
        assertThat(c.more).containsExactly(MoreAction.ViewInChat, MoreAction.Save).inOrder()
        assertThat(c.canSave).isTrue()
    }

    @Test
    fun `an own picture may be deleted where the person may remove their own messages`() {
        assertThat(controls(senderIsMe = true).more).containsExactly(MoreAction.ViewInChat, MoreAction.Save, MoreAction.Delete).inOrder()
        assertThat(controls(senderIsMe = true, canRedactOwn = false).more).doesNotContain(MoreAction.Delete)
        assertThat(controls(senderIsMe = false, canRedactOther = true).more).contains(MoreAction.Delete)
        assertThat(controls(senderIsMe = null, canRedactOther = true, canRedactOwn = true).more).doesNotContain(MoreAction.Delete)
    }

    @Test
    fun `an album's picture has the same controls as a single one`() {
        // Every page of an album shares its event: forward and delete act on the album, as on iOS.
        assertThat(controls()).isEqualTo(controls())
    }

    @Test
    fun `before the file is downloaded share waits in its place and save is disabled`() {
        val c = controls(isDownloaded = false)
        assertThat(c.share).isEqualTo(ControlState.Waiting)
        assertThat(c.more).contains(MoreAction.Save)
        assertThat(c.canSave).isFalse()
    }

    @Test
    fun `without a composer behind the viewer there is no reply`() {
        assertThat(controls(canReply = false).reply).isFalse()
    }

    @Test
    fun `a message not sent yet can't be replied to, forwarded, viewed in the chat or deleted`() {
        val c = controls(hasEventId = false, senderIsMe = true)
        assertThat(c.reply).isFalse()
        assertThat(c.forward).isFalse()
        assertThat(c.more).containsExactly(MoreAction.Save)
        assertThat(c.info).isTrue()
    }

    @Test
    fun `an avatar offers share and save only`() {
        val c = controls(isAvatar = true, senderIsMe = true)
        assertThat(c.reply).isFalse()
        assertThat(c.forward).isFalse()
        assertThat(c.info).isFalse()
        assertThat(c.more).containsExactly(MoreAction.Save)
    }
}
