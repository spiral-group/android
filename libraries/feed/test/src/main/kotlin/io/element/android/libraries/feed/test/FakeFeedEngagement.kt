/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.test

import io.element.android.libraries.feed.api.FeedEngagement
import io.element.android.libraries.feed.api.FeedEngagementResult
import io.element.android.tests.testutils.lambda.lambdaError

class FakeFeedEngagement(
    private val toggleLikeResult: suspend (String) -> FeedEngagementResult = { lambdaError() },
    private val setHiddenResult: suspend (String, Boolean) -> FeedEngagementResult = { _, _ -> lambdaError() },
) : FeedEngagement {
    override suspend fun toggleLike(postId: String) = toggleLikeResult(postId)

    override suspend fun setHidden(postId: String, isHidden: Boolean) = setHiddenResult(postId, isHidden)
}
