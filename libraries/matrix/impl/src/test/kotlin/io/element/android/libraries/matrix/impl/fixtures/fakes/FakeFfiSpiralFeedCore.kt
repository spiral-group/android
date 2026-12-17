/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.fixtures.fakes

import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.SpiralCreateCommentAnswer
import org.matrix.rustcomponents.sdk.SpiralCreatePostAnswer
import org.matrix.rustcomponents.sdk.SpiralFeedCore
import org.matrix.rustcomponents.sdk.SpiralFeedList
import org.matrix.rustcomponents.sdk.SpiralFeedListAnswer
import org.matrix.rustcomponents.sdk.SpiralFeedListAnswerer
import org.matrix.rustcomponents.sdk.SpiralFeedListValues
import org.matrix.rustcomponents.sdk.SpiralFeedListView
import org.matrix.rustcomponents.sdk.SpiralFeedListener
import org.matrix.rustcomponents.sdk.SpiralFeedView
import org.matrix.rustcomponents.sdk.SpiralFeedViewValue
import org.matrix.rustcomponents.sdk.SpiralPostAnswer
import org.matrix.rustcomponents.sdk.SpiralPostValues
import org.matrix.rustcomponents.sdk.SpiralSyncStatus
import org.matrix.rustcomponents.sdk.TaskHandle

/** Records the steps it is asked for in [calls]; what it holds is set by the test. */
class FakeFfiSpiralFeedCore(
    val calls: MutableList<String> = mutableListOf(),
    var heldList: SpiralFeedListView? = null,
    var status: SpiralSyncStatus? = null,
    var posts: Map<String, SpiralPostValues> = emptyMap(),
) : SpiralFeedCore(NoHandle) {
    /** What the last answerer said, given [heldList]. */
    var answered: SpiralFeedListAnswer? = null
    val listeners = mutableListOf<Pair<SpiralFeedView, SpiralFeedListener>>()

    override fun forget() {
        calls += "forget"
    }

    override fun finishList(ticket: ULong, answerer: SpiralFeedListAnswerer) {
        calls += "finishList($ticket)"
        answered = answerer.answer(heldList?.let { SpiralFeedListValues(it.ids, it.nextCursor) })
    }

    override fun finishPost(ticket: ULong, answer: SpiralPostAnswer) {
        calls += "finishPost($ticket, $answer)"
    }

    override fun finishCreatePost(ticket: ULong, answer: SpiralCreatePostAnswer) {
        calls += "finishCreatePost($ticket, $answer)"
    }

    override fun finishCreateComment(ticket: ULong, answer: SpiralCreateCommentAnswer) {
        calls += "finishCreateComment($ticket, $answer)"
    }

    override fun showList(list: SpiralFeedList, owner: ULong) {
        calls += "showList($list, $owner)"
    }

    override fun publish(key: String) {
        calls += "publish($key)"
    }

    override fun list(list: SpiralFeedList): SpiralFeedListView? = heldList

    override fun post(id: String): SpiralPostValues? = posts[id]

    override fun status(): SpiralSyncStatus? = status

    override fun subscribe(view: SpiralFeedView, listener: SpiralFeedListener): TaskHandle {
        listeners += view to listener
        listener.onUpdate(SpiralFeedViewValue.Status(status))
        return FakeFfiTaskHandle(cancelResult = { calls += "unsubscribe($view)" })
    }
}
