/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.datasource

import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.mediaviewer.impl.model.GroupedMediaItems
import io.element.android.tests.testutils.lambda.lambdaError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeMediaGalleryDataSource(
    initialData: AsyncData<GroupedMediaItems> = AsyncData.Uninitialized,
    private val isReadyResult: () -> Boolean = { true },
    private val startLambda: () -> Unit = { lambdaError() },
    private val loadMoreLambda: (Timeline.PaginationDirection) -> Unit = { lambdaError() },
    private val deleteItemLambda: (EventId) -> Unit = { lambdaError() },
    private val loadMoreResult: (Timeline.PaginationDirection) -> Result<Unit> = { Result.success(Unit) }, // AGENT-PLATFORM
    private val restartLambda: () -> Unit = { lambdaError() }, // AGENT-PLATFORM
    override val readFailure: MutableStateFlow<Throwable?> = MutableStateFlow(null), // AGENT-PLATFORM
) : MediaGalleryDataSource {
    override fun start(coroutineScope: CoroutineScope) = startLambda()

    private val groupedMediaItemsFlow = MutableStateFlow(initialData)

    override val isReady: Boolean get() = isReadyResult()

    override fun groupedMediaItemsFlow(): Flow<AsyncData<GroupedMediaItems>> {
        return groupedMediaItemsFlow
    }

    suspend fun emitGroupedMediaItems(groupedMediaItems: AsyncData<GroupedMediaItems>) {
        groupedMediaItemsFlow.emit(groupedMediaItems)
    }

    override fun getLastData(): AsyncData<GroupedMediaItems> {
        return groupedMediaItemsFlow.replayCache.firstOrNull() ?: AsyncData.Uninitialized
    }

    override suspend fun loadMore(direction: Timeline.PaginationDirection): Result<Unit> { // AGENT-PLATFORM
        loadMoreLambda(direction)
        return loadMoreResult(direction) // AGENT-PLATFORM
    }

    override fun restart(coroutineScope: CoroutineScope) = restartLambda() // AGENT-PLATFORM

    override suspend fun deleteItem(eventId: EventId) {
        deleteItemLambda(eventId)
    }
}
