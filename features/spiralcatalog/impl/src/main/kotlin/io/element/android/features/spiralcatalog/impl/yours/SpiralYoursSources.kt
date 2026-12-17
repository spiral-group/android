/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.yours

import android.content.Context
import android.content.res.Configuration
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.PersonalAgentDm
import io.element.android.libraries.agents.api.personalAgentDms
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.spiral.strings.SpiralStrings
import java.util.Locale

/**
 * The DMs with the person's own agents, where «Yours»'s generation threads are (I7 § 1.5, iOS `RoomFlowCoordinator.directMessages`). A
 * read that fails is a failure, never «no DMs».
 */
fun interface SpiralYoursDms {
    suspend fun read(): Result<List<RoomId>>
}

/**
 * Every shipped language's `screen_room_interactive_post_request_body`, each once, as P-7 takes them (`spiral_post_request_room_name`):
 * a root is written in the language the app had when its thread began, so the current language alone would lose the older threads.
 */
fun interface SpiralRequestBodyFormats {
    fun all(): List<String>
}

/** Where «Yours» goes (I7 § 1.5): the I6 thread. */
interface SpiralYoursNavigator {
    /** The generation thread [threadId] of the DM [dmRoomId], opened over [publishRoomId], the room its post goes into. */
    fun openThread(dmRoomId: RoomId, threadId: ThreadId, publishRoomId: RoomId)

    /** «Describe a new one»: a new I6 thread, with no seed. */
    fun describeNew()
}

/**
 * The DM of each of the person's own agents, as the agents store's read models name it, read by the rule I6's «Change» reads them by
 * (`AgentsStore.personalAgentDms`): a read that can't be sure fails the whole, never «no DMs».
 */
class AgentsStoreSpiralYoursDms(
    private val agentsStore: AgentsStore,
) : SpiralYoursDms {
    override suspend fun read(): Result<List<RoomId>> = agentsStore.personalAgentDms().map { dms -> dms.map(PersonalAgentDm::dmRoomId) }
}

/**
 * The request body of every language the app ships, read from the app's resources, each once: the resources' own locales, and the
 * default. Read once in the process, as they don't change while the app runs.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidSpiralRequestBodyFormats(
    @ApplicationContext private val context: Context,
) : SpiralRequestBodyFormats {
    private val formats by lazy {
        val tags = listOf("") + context.resources.assets.locales
        tags.map { tag ->
            val configuration = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
            context.createConfigurationContext(configuration).getString(SpiralStrings.screen_room_interactive_post_request_body)
        }.distinct()
    }

    override fun all(): List<String> = formats
}
