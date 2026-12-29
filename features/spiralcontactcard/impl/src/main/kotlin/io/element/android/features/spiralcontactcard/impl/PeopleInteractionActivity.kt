/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.annotation.VisibleForTesting
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.features.call.api.ElementCallEntryPoint
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.deeplink.api.DeepLinkCreator
import kotlinx.coroutines.launch
import timber.log.Timber

@ContributesTo(AppScope::class)
interface PeopleInteractionActivityBindings {
    fun inject(activity: PeopleInteractionActivity)
}

/** A call, video call or message the system asks Spiral to start with one person of its People Directory. */
data class PeopleInteraction(val kind: CardKind, val query: DirectorySubQuery)

/**
 * What [PeopleInteractionActivity] takes from its intent: the action, the interaction type and the first sub-query of the query
 * arguments, which names one person by phone or by lookup key. Anything else is refused.
 */
object PeopleInteractionIntent {
    fun of(intent: Intent?, packageName: String): PeopleInteraction? {
        intent ?: return null
        if (intent.action != PeopleContractNames.ACTION_START_PEOPLE_INTERACTION) return null
        val kind = when (intent.getStringExtra(PeopleContractNames.EXTRA_PEOPLE_INTERACTION_TYPE)) {
            PeopleContractNames.PEOPLE_INTERACTION_TYPE_VOICE -> CardKind.CALL
            PeopleContractNames.PEOPLE_INTERACTION_TYPE_VIDEO -> CardKind.VIDEO
            PeopleContractNames.PEOPLE_INTERACTION_TYPE_MESSAGE -> CardKind.MESSAGE
            else -> return null
        }
        val args = IntentCompat.getParcelableExtra(intent, PeopleContractNames.EXTRA_PEOPLE_QUERY_ARGS, Bundle::class.java)
        val query = PeopleDirectoryProvider.subQueriesOf(args, packageName).firstOrNull() ?: return null
        val value = query.values.singleOrNull() ?: return null
        return PeopleInteraction(kind, query.copy(values = listOf(value)))
    }
}

/**
 * The system's entry into Spiral from a person of its People Directory (T5): a dialer or contacts app asks the system for the
 * interaction, and the system starts this activity. It does what a tap on the person's card row does (T4): starts the call, opens the
 * chat, or the person's profile when there is no chat yet, or opens Spiral with a short message when the person is no longer listed.
 *
 * Only the system can start it: the manifest guards it with `BIND_DIRECTORY_SEARCH`. It shows nothing of its own, and goes once it has
 * acted; a recreation never acts twice.
 */
class PeopleInteractionActivity : ComponentActivity() {
    @Inject lateinit var source: PeopleDirectorySource
    @Inject lateinit var resolver: ContactActionResolver
    @Inject lateinit var elementCallEntryPoint: ElementCallEntryPoint
    @Inject lateinit var deepLinkCreator: DeepLinkCreator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val interaction = PeopleInteractionIntent.of(intent, packageName)
        if (savedInstanceState != null || interaction == null) {
            if (interaction == null) Timber.w("A People Directory interaction was refused")
            finish()
            return
        }
        bindingsOf(this).inject(this)
        lifecycleScope.launch {
            val action = source.people().fold(
                onSuccess = { people -> actionFor(interaction, people) },
                onFailure = {
                    Timber.w("The People Directory could not be read: ${it.javaClass.simpleName}")
                    ContactAction.Failed
                },
            )
            performContactAction(action, elementCallEntryPoint, deepLinkCreator)
            finish()
        }
    }

    /**
     * The one person the system's query names. A lookup key names one; a number two people share (a home line) names both, and then
     * nobody is called or messaged: Spiral opens on its chats rather than risk the wrong person.
     */
    private suspend fun actionFor(interaction: PeopleInteraction, people: List<DirectoryPerson>): ContactAction {
        val persons = answerDirectory(listOf(interaction.query), people).map { it.person }.distinctBy { it.lookupKey }
        return if (persons.size > 1) ContactAction.Ambiguous else resolver.resolve(persons.singleOrNull(), interaction.kind)
    }

    companion object {
        @VisibleForTesting
        internal var bindingsOf: (Context) -> PeopleInteractionActivityBindings = { it.bindings() }
    }
}
