/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl

import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.impl.engagement.DefaultFeedEngagement
import io.element.android.libraries.feed.impl.store.DefaultFeedStore
import io.element.android.libraries.feed.test.FakeFeedCoreFactory
import io.element.android.libraries.feed.test.FakeFeedDraftStore
import io.element.android.libraries.platformsync.test.CoreDelivery
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

/** Cores that hand their effects over on the test's dispatcher, after the step, as the SDK's do from a thread of their own. */
internal fun TestScope.aFeedCoreFactory() =
    FakeFeedCoreFactory(CoreDelivery(CoreDelivery.OnDispatcher().apply { dispatcher = StandardTestDispatcher(testScheduler) }))

/** The session's own store, over [service]: the rules a page must never get round (send once by key, roll back) are its. Its core is [cores]'s. */
internal fun TestScope.aRealFeedStore(
    sessionScope: CoroutineScope,
    service: FeedService,
    cores: FakeFeedCoreFactory = aFeedCoreFactory(),
) = DefaultFeedStore(
    sessionCoroutineScope = sessionScope,
    dispatchers = testCoroutineDispatchers(),
    service = service,
    drafts = FakeFeedDraftStore(),
    coreFactory = cores,
)

internal fun aRealFeedEngagement(store: DefaultFeedStore, service: FeedService, sessionScope: CoroutineScope) =
    DefaultFeedEngagement(store, service, sessionScope)
