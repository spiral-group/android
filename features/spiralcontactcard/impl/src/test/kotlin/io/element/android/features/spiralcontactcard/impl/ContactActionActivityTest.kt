/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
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
class ContactActionActivityTest {
    private val me = SessionId("@me:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val dm = RoomId("!dm:spiral.md")
    private val match = ContactMatch("l1", "key-olena", E164("+380501234567"), olena)
    private val ids = ContactCardIds(ContactCardSecret { ByteArray(32) { 5 } })
    private val provider = FakeContactCardProvider().apply {
        tapped[1] = TappedRow(CardKind.CALL, ids.of(me, olena, match.number))
        tapped[2] = TappedRow(CardKind.MESSAGE, ids.of(me, olena, match.number))
    }
    private var dmResult: Result<RoomId?> = Result.success(dm)
    private var store = FakeContactMatchStore(mapOf(me to listOf(match)))
    private val started = mutableListOf<CallData>()
    private var injected = 0
    private val main = ComponentName(ApplicationProvider.getApplicationContext(), "io.element.android.x.MainActivity")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(main)
            addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        }
        ContactActionActivity.bindingsOf = {
            object : ContactActionActivityBindings {
                override fun inject(activity: ContactActionActivity) {
                    injected++
                    val client = FakeMatrixClient(sessionId = me).apply { givenFindDmResult(dmResult) }
                    activity.resolver = ContactActionResolver(
                        provider,
                        ids,
                        InMemorySessionStore(listOf(aSessionData(sessionId = me.value, isTokenValid = true))),
                        store,
                        FakeMatrixClientProvider { Result.success(client) },
                        SpiralLinks("spiral.md"),
                        // Robolectric's main looper for all three, so that idling it runs the whole tap
                        CoroutineDispatchers(io = Dispatchers.Main, computation = Dispatchers.Main, main = Dispatchers.Main),
                    )
                    activity.elementCallEntryPoint = FakeElementCallEntryPoint(startCallResult = { started += it })
                    activity.deepLinkCreator = { sessionId, roomId, _, _ -> "elementx://open/${sessionId.value}/${roomId?.value.orEmpty()}" }
                }
            }
        }
    }

    @After
    fun tearDown() {
        ContactActionActivity.bindingsOf = { error("not set") }
    }

    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val activityName get() = ComponentName(context, ContactActionActivity::class.java)
    private val aliasName get() = ComponentName(context, ContactActionIntent.CALL_ALIAS)

    /** As the contacts app sends it: the call rows resolve to the alias, the message row to the activity. */
    private fun tap(dataId: Long, kind: CardKind = CardKind.CALL) =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse("content://com.android.contacts/data/$dataId"), kind.mimeType)
            .setComponent(if (kind == CardKind.MESSAGE) activityName else aliasName)

    private fun launch(intent: Intent): ContactActionActivity {
        val activity = Robolectric.buildActivity(ContactActionActivity::class.java, intent).setup().get()
        ShadowLooper.idleMainLooper()
        return activity
    }

    @Test
    fun `a tap on the call row starts the call and goes`() {
        val activity = launch(tap(1))
        assertThat(started).containsExactly(CallData(me, dm, isAudioCall = true))
        assertThat(activity.isFinishing).isTrue()
    }

    @Test
    fun `a tap on the message row opens the chat in Spiral`() {
        val activity = launch(tap(2, CardKind.MESSAGE))
        val next = shadowOf(activity).nextStartedActivity
        assertThat(next.component).isEqualTo(main)
        assertThat(next.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(next.data.toString()).isEqualTo("elementx://open/${me.value}/${dm.value}")
        assertThat(started).isEmpty()
    }

    @Test
    fun `a person no longer matched opens Spiral with a message`() {
        store = FakeContactMatchStore()
        val activity = launch(tap(1))
        assertThat(shadowOf(activity).nextStartedActivity.component).isEqualTo(main)
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo("This contact is no longer found on Spiral.")
        assertThat(started).isEmpty()
    }

    @Test
    fun `anything but a view of one of Spiral's rows is refused before anything is read`() {
        listOf(
            Intent(Intent.ACTION_CALL, Uri.parse("tel:+380501234567")),
            tap(1).setAction(Intent.ACTION_EDIT),
            tap(1).setDataAndType(Uri.parse("content://com.evil/data/1"), CardKind.CALL.mimeType),
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://com.android.contacts/data/1"), "vnd.android.cursor.item/phone_v2"),
        ).forEach { intent ->
            val activity = launch(intent)
            assertThat(activity.isFinishing).isTrue()
            assertThat(shadowOf(activity).nextStartedActivity).isNull()
        }
        assertThat(injected).isEqualTo(0)
        assertThat(started).isEmpty()
    }

    @Test
    fun `a row that isn't Spiral's in the provider starts nothing`() {
        val activity = launch(tap(77))
        assertThat(activity.isFinishing).isTrue()
        assertThat(shadowOf(activity).nextStartedActivity).isNull()
        assertThat(started).isEmpty()
    }

    @Test
    fun `no direct chat opens the person's profile in Spiral`() {
        dmResult = Result.success(null)
        val activity = launch(tap(1))
        val next = shadowOf(activity).nextStartedActivity
        assertThat(next.component).isEqualTo(main)
        assertThat(next.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(next.data.toString()).isEqualTo("spiral:///@olena")
        assertThat(started).isEmpty()
    }

    @Test
    fun `a call row sent to the activity's own name, around the alias, is refused`() {
        val activity = launch(tap(1).setComponent(activityName))
        assertThat(activity.isFinishing).isTrue()
        assertThat(shadowOf(activity).nextStartedActivity).isNull()
        assertThat(injected).isEqualTo(0)
        assertThat(started).isEmpty()
    }

    @Test
    fun `only a holder of CALL_PHONE reaches the call rows, and of READ_CONTACTS the message row`() {
        val packageManager = context.packageManager
        assertThat(packageManager.getActivityInfo(aliasName, 0).permission).isEqualTo(Manifest.permission.CALL_PHONE)
        assertThat(packageManager.getActivityInfo(activityName, 0).permission).isEqualTo(Manifest.permission.READ_CONTACTS)
        fun handlers(kind: CardKind) = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://com.android.contacts/data/1"), kind.mimeType),
            0,
        ).map { it.activityInfo.name }
        assertThat(handlers(CardKind.CALL)).containsExactly(ContactActionIntent.CALL_ALIAS)
        assertThat(handlers(CardKind.VIDEO)).containsExactly(ContactActionIntent.CALL_ALIAS)
        assertThat(handlers(CardKind.MESSAGE)).containsExactly(ContactActionActivity::class.java.name)
    }
}
