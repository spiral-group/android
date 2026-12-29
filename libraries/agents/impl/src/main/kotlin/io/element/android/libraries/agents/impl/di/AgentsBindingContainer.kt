/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.ApprovalDecisions
import io.element.android.libraries.agents.api.OwnAgents
import io.element.android.libraries.agents.api.OwnAgentsOfAccounts
import io.element.android.libraries.agents.api.core.AgentsCoreFactory
import io.element.android.libraries.agents.impl.approval.ApprovalsInFlight
import io.element.android.libraries.agents.impl.approval.DefaultApprovalDecisions
import io.element.android.libraries.agents.impl.store.AgentsReader
import io.element.android.libraries.agents.impl.store.DefaultAgentsStore
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.PerClientObject
import io.element.android.libraries.platformsync.api.SessionStartHook
import kotlinx.coroutines.CoroutineScope

@BindingContainer
@ContributesTo(SessionScope::class)
object AgentsBindingContainer {
    @Provides
    fun providesOwnAgents(ofAccounts: OwnAgentsOfAccounts, matrixClient: MatrixClient): OwnAgents = ofAccounts.of(matrixClient)

    @Provides
    fun providesApprovalDecisions(
        client: AgentPlatformClient,
        inFlight: ApprovalsInFlight,
        @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
    ): ApprovalDecisions = DefaultApprovalDecisions(client, inFlight, sessionCoroutineScope)

    /** The client's store, made by the first session graph over it ([AgentsStores]). */
    @Provides
    @SingleIn(SessionScope::class)
    fun providesDefaultAgentsStore(
        stores: AgentsStores,
        matrixClient: MatrixClient,
        @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
        dispatchers: CoroutineDispatchers,
        reader: AgentsReader,
        coreFactory: AgentsCoreFactory,
    ): DefaultAgentsStore = stores.of(matrixClient) { DefaultAgentsStore(sessionCoroutineScope, dispatchers, reader, coreFactory) }

    @Provides
    fun providesAgentsStore(store: DefaultAgentsStore): AgentsStore = store

    @Provides
    @IntoSet
    fun providesAgentsStoreStartHook(store: DefaultAgentsStore): SessionStartHook = store
}

/** Each client's [DefaultAgentsStore]: a session graph made anew over the client, with a recreated activity, reads nothing again. */
@SingleIn(AppScope::class)
@Inject
class AgentsStores : PerClientObject<DefaultAgentsStore>()
