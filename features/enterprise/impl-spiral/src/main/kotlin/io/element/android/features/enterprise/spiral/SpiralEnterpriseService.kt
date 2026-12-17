/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.enterprise.spiral

import androidx.compose.ui.graphics.Color
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.features.enterprise.api.BugReportUrl
import io.element.android.features.enterprise.api.EnterpriseService
import io.element.android.libraries.matrix.api.ClientUrlContentFetcher
import io.element.android.libraries.matrix.api.accountprovider.AccountProvider
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Spiral's answers to what upstream lets a deployment decide: the app signs in to Spiral's homeserver and to no other,
 * pushes go through Spiral's gateway, and there is nowhere to send a bug report to.
 */
@ContributesBinding(AppScope::class)
class SpiralEnterpriseService : EnterpriseService {
    private val accountProvider = AccountProvider.Managed(
        serverName = SpiralEnvironment.SERVER_NAME,
        baseUrl = SpiralEnvironment.HOMESERVER_URL,
        // The dev stack has no TLS, so its homeserver cannot be discovered from the server name.
        canUseServerName = SpiralEnvironment.server != SpiralEnvironment.Server.DEV,
    )

    override suspend fun isEnterpriseUser(sessionId: SessionId) = false

    override suspend fun tweakMasUrl(url: String, urlContentFetcher: ClientUrlContentFetcher) = url

    override fun accountProviderAllowList(): List<AccountProvider> = listOf(accountProvider)

    override fun canConnectToAnyAccountProvider() = false

    override suspend fun isAllowedToConnectToAccountProvider(accountProvider: AccountProvider): Boolean {
        return this.accountProvider.matches(accountProvider)
    }

    // Upstream asks the homeserver whether it wants Element Pro. Spiral's never does.
    override suspend fun isElementProEnforced(serverName: String) = false

    override suspend fun overrideBrandColor(sessionId: SessionId?, brandColor: String?) = Unit

    override fun brandColorsFlow(sessionId: SessionId?): Flow<Color?> = flowOf(null)

    // Where Spiral's palette goes.
    override fun semanticColorsFlow(sessionId: SessionId?): Flow<SemanticColorsLightDark> = flowOf(SemanticColorsLightDark.default)

    override fun firebasePushGateway(): String = SpiralEnvironment.PUSH_GATEWAY_URL

    // The default of upstream: UnifiedPush goes through the gateway of the distributor, or the public one.
    override fun unifiedPushDefaultPushGateway(): String? = null

    override fun bugReportUrlFlow(sessionId: SessionId?): Flow<BugReportUrl> = flowOf(BugReportUrl.Disabled)

    override fun getNoisyNotificationChannelId(sessionId: SessionId): String? = null
}
