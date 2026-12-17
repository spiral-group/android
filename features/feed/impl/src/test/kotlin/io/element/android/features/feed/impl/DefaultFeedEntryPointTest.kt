/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedPages
import org.junit.Test

/** One rule for taps: a control is offered only where its page is built, and the screens learn which from here. */
class DefaultFeedEntryPointTest {
    private val entryPoint = DefaultFeedEntryPoint()

    @Test
    fun `this build has every page`() {
        val built = listOf(
            FeedTarget.Composer,
            FeedTarget.Post("p"),
            FeedTarget.Author("@a:b"),
            FeedTarget.OwnPosts,
            FeedTarget.Likers("p"),
            FeedTarget.Activity,
            FeedTarget.Notices,
            FeedTarget.Report(FeedReportSubject.Post("p")),
            FeedTarget.Report(FeedReportSubject.Comment("c")),
            FeedTarget.Report(FeedReportSubject.Author("@a:b")),
            FeedTarget.Share("p"),
        )
        built.forEach { assertThat(entryPoint.canOpen(it)).isTrue() }
    }

    @Test
    fun `the cards' pages are the entry point's, and the previews draw the same`() {
        assertThat(FeedPages.of(entryPoint)).isEqualTo(FeedPages.BUILT)
    }
}
