/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.api.CallData
import io.element.android.features.call.test.FakeElementCallEntryPoint
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import io.element.android.libraries.spirallinks.SpiralLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
class PeopleInteractionActivityTest {
    private val me = SessionId("@me:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val dm = RoomId("!dm:spiral.md")
    private val match = ContactMatch("l1", "key-olena", E164("+380501234567"), olena)
    private val taras = UserId("@taras:spiral.md")

    // A shared home number: the same book contact's number matched to two people
    private val tarasSameNumber = ContactMatch("l1", "key-olena", E164("+380501234567"), taras)
    private val ids = ContactCardIds(ContactCardSecret { ByteArray(32) { 6 } })
    private val provider = FakeContactCardProvider(
        book = mutableMapOf("key-olena" to BookContact(contactId = 1, rawContactIds = listOf(11))),
        names = mutableMapOf(1L to "Olena (mum)"),
    )
    private val sessions = InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = true)))
    private val store = FakeContactMatchStore(mapOf(me to listOf(match)))
    private val started = mutableListOf<CallData>()

    // Robolectric's main looper for everything, so that idling it runs the whole interaction
    private val dispatchers = CoroutineDispatchers(io = Dispatchers.Main, computation = Dispatchers.Main, main = Dispatchers.Main)
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val main = ComponentName(ApplicationProvider.getApplicationContext(), "io.element.android.x.MainActivity")

    @Before
    fun setUp() = runTest {
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(main)
            addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        }
        mirror()
        PeopleInteractionActivity.bindingsOf = {
            object : PeopleInteractionActivityBindings {
                override fun inject(activity: PeopleInteractionActivity) {
                    val client = FakeMatrixClient(sessionId = me).apply { givenFindDmResult(Result.success(dm)) }
                    activity.source = PeopleDirectorySource(provider, CardPeople(provider, ids), DefaultDirectoryAccounts(sessions), store, dispatchers)
                    activity.resolver = ContactActionResolver(
                        provider,
                        ids,
                        sessions,
                        store,
                        FakeMatrixClientProvider { Result.success(client) },
                        SpiralLinks("spiral.md"),
                        dispatchers,
                    )
                    activity.elementCallEntryPoint = FakeElementCallEntryPoint(startCallResult = { started += it })
                    activity.deepLinkCreator = { sessionId, roomId, _, _ -> "elementx://open/${sessionId.value}/${roomId?.value.orEmpty()}" }
                }
            }
        }
    }

    /** The card as T4's mirror writes it from the store. */
    private suspend fun mirror() {
        val unconfined = CoroutineDispatchers(io = Dispatchers.Unconfined, computation = Dispatchers.Unconfined, main = Dispatchers.Unconfined)
        ContactCardMirror(
            provider = provider,
            people = CardPeople(provider, ids),
            labels = { CardLabels("a", "v", "m") },
            memory = FakeContactCardMemory(),
            sessionStore = sessions,
            store = store,
            dispatchers = unconfined,
            changes = {},
        ).mirrorNow()
    }

    @After
    fun tearDown() {
        PeopleInteractionActivity.bindingsOf = { error("not set") }
    }

    /** As the system's PendingIntent carries it: the type and a query naming one person. */
    private fun interaction(type: String, selectionType: String = PeopleContractNames.SELECTION_TYPE_PHONE, value: String = "+380501234567") =
        Intent(PeopleContractNames.ACTION_START_PEOPLE_INTERACTION)
            .setComponent(ComponentName(context, PeopleInteractionActivity::class.java))
            .putExtra(PeopleContractNames.EXTRA_PEOPLE_INTERACTION_TYPE, type)
            .putExtra(
                PeopleContractNames.EXTRA_PEOPLE_QUERY_ARGS,
                Bundle().apply {
                    putParcelableArrayList(
                        PeopleContractNames.QUERY_ARG_QUERIES,
                        arrayListOf(
                            Bundle().apply {
                                putString(PeopleContractNames.QUERY_ARG_PACKAGE, context.packageName)
                                putString(PeopleContractNames.QUERY_ARG_SELECTION_TYPE, selectionType)
                                putStringArray(PeopleContractNames.QUERY_ARG_SELECTION_VALUE, arrayOf(value))
                            }
                        ),
                    )
                },
            )

    private fun launch(intent: Intent): PeopleInteractionActivity {
        val activity = Robolectric.buildActivity(PeopleInteractionActivity::class.java, intent).setup().get()
        ShadowLooper.idleMainLooper()
        return activity
    }

    @Test
    fun `a voice interaction starts an audio call in the direct chat and goes`() {
        val activity = launch(interaction(PeopleContractNames.PEOPLE_INTERACTION_TYPE_VOICE))
        assertThat(started).containsExactly(CallData(me, dm, isAudioCall = true))
        assertThat(activity.isFinishing).isTrue()
    }

    @Test
    fun `a video interaction by the person's lookup key starts a video call`() {
        val key = ids.of(me, olena, match.number)
        launch(interaction(PeopleContractNames.PEOPLE_INTERACTION_TYPE_VIDEO, PeopleContractNames.SELECTION_TYPE_LOOKUP_KEY, key))
        assertThat(started).containsExactly(CallData(me, dm, isAudioCall = false))
    }

    @Test
    fun `a message interaction opens the chat in Spiral`() {
        val activity = launch(interaction(PeopleContractNames.PEOPLE_INTERACTION_TYPE_MESSAGE))
        val next = shadowOf(activity).nextStartedActivity
        assertThat(next.component).isEqualTo(main)
        assertThat(next.data.toString()).isEqualTo("elementx://open/${me.value}/${dm.value}")
        assertThat(started).isEmpty()
    }

    @Test
    fun `a person no longer listed opens Spiral with a message`() = runTest {
        store.update(me, store.generation(me)) { emptyList() }
        val activity = launch(interaction(PeopleContractNames.PEOPLE_INTERACTION_TYPE_VOICE))
        assertThat(shadowOf(activity).nextStartedActivity.component).isEqualTo(main)
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo("This contact is no longer found on Spiral.")
        assertThat(started).isEmpty()
    }

    @Test
    fun `with no account signed in, Spiral opens asking to sign in`() = runTest {
        sessions.updateData(aSessionData(sessionId = me.value, isTokenValid = false))
        val activity = launch(interaction(PeopleContractNames.PEOPLE_INTERACTION_TYPE_VOICE))
        assertThat(shadowOf(activity).nextStartedActivity.component).isEqualTo(main)
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo("Sign in to Spiral to reach this contact.")
        assertThat(started).isEmpty()
    }

    @Test
    fun `a directory that could not be read opens Spiral with an error, never a call`() {
        provider.failRows = true
        val activity = launch(interaction(PeopleContractNames.PEOPLE_INTERACTION_TYPE_VOICE))
        assertThat(shadowOf(activity).nextStartedActivity.component).isEqualTo(main)
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo("Sorry, an error occurred")
        assertThat(started).isEmpty()
    }

    @Test
    fun `a number two people share calls nobody, Spiral opens on its chats`() = runTest {
        store.update(me, store.generation(me)) { listOf(match, tarasSameNumber) }
        mirror()
        listOf(PeopleContractNames.PEOPLE_INTERACTION_TYPE_VOICE, PeopleContractNames.PEOPLE_INTERACTION_TYPE_MESSAGE).forEach { type ->
            val activity = launch(interaction(type))
            val next = shadowOf(activity).nextStartedActivity
            assertThat(next.component).isEqualTo(main)
            assertThat(next.data).isNull()
            assertThat(activity.isFinishing).isTrue()
        }
        assertThat(ShadowToast.getLatestToast()).isNull()
        assertThat(started).isEmpty()
    }

    @Test
    fun `a number two people share, asked by one's lookup key, reaches that one`() = runTest {
        store.update(me, store.generation(me)) { listOf(match, tarasSameNumber) }
        mirror()
        val key = ids.of(me, taras, tarasSameNumber.number)
        launch(interaction(PeopleContractNames.PEOPLE_INTERACTION_TYPE_VOICE, PeopleContractNames.SELECTION_TYPE_LOOKUP_KEY, key))
        assertThat(started).containsExactly(CallData(me, dm, isAudioCall = true))
    }

    @Test
    fun `anything but an interaction with one person is refused before anything is read`() {
        listOf(
            interaction(PeopleContractNames.PEOPLE_INTERACTION_TYPE_VOICE).setAction(Intent.ACTION_VIEW),
            interaction("com.android.people.PEOPLE_INTERACTION_TYPE_UNKNOWN"),
            interaction(PeopleContractNames.PEOPLE_INTERACTION_TYPE_VOICE).apply { removeExtra(PeopleContractNames.EXTRA_PEOPLE_QUERY_ARGS) },
        ).forEach { intent ->
            val activity = launch(intent)
            assertThat(activity.isFinishing).isTrue()
            assertThat(shadowOf(activity).nextStartedActivity).isNull()
        }
        assertThat(started).isEmpty()
    }
}
