/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.test.A_POST_ID
import io.element.android.libraries.feed.test.FakeFeedEngagement
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.FakeFeedStore
import io.element.android.libraries.feed.test.aFeedPost
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test

class SpiralFeedPostPageViewTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the comment field's text survives the activity being made again`() = with(rule) {
        val scope = MainScope()
        val service = FakeFeedService(
            postResult = { _, _ -> awaitCancellation() },
            commentsResult = { _, _, _ -> awaitCancellation() },
            standingResult = { awaitCancellation() },
        )
        val store = FakeFeedStore().apply { posts.value = mapOf(A_POST_ID to FeedPostEntry.Held(aFeedPost())) }
        val snackbars = SnackbarDispatcher()
        val presenter = FeedPostPagePresenter(
            model = FeedPostModel(
                postId = A_POST_ID,
                scope = scope,
                sessionScope = scope,
                service = service,
                store = store,
                engagement = FakeFeedEngagement(),
                snackbarDispatcher = snackbars,
                deletes = FeedPostDeletes(),
                restored = FeedPostSavedState.NEW,
                onClose = {},
            ),
            store = store,
            service = service,
            matrixClient = FakeMatrixClient(),
            snackbarDispatcher = snackbars,
            pages = FeedPages.BUILT,
        )
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            SpiralFeedPostPageView(state = presenter.present(), onBack = {}, onOpen = {})
        }
        onNodeWithTag(TestTags.spiralFeedCommentField.value).performTextInput("Half a thought")
        restoration.emulateSavedInstanceStateRestore()
        onNodeWithTag(TestTags.spiralFeedCommentField.value).assertTextEquals("Half a thought")
        scope.cancel()
    }
}
