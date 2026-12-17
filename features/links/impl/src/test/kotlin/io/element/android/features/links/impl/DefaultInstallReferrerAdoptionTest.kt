/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.links.api.InstallReferrerSource
import io.element.android.features.links.api.PendingInviteStore
import io.element.android.features.links.api.ReferrerResult
import io.element.android.features.links.test.FakePendingInviteStore
import io.element.android.libraries.oauth.api.OAuthRequest
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spirallinks.InviteLookup
import io.element.android.libraries.spirallinks.PendingInvite
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import timber.log.Timber
import java.io.IOException

/** W2, §§ 11 and 13.6: the invitation Google Play carries across the install, read once. */
class DefaultInstallReferrerAdoptionTest {
    private val logs = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            logs += message
        }
    }.also { Timber.plant(it) }

    @After
    fun tearDown() = Timber.uproot(tree)

    private class Source(var answer: suspend () -> ReferrerResult) : InstallReferrerSource {
        var reads = 0
        override suspend fun read(): ReferrerResult {
            reads++
            return answer()
        }
    }

    /** One file for every adoption made of it: a second launch of the same install. */
    private class Disk : PreferenceDataStoreFactory {
        private val file = java.io.File.createTempFile("referrer", ".preferences_pb").apply { delete() }
        private val dataStore by lazy { androidx.datastore.preferences.core.PreferenceDataStoreFactory.create { file } }
        override fun create(name: String) = dataStore
    }

    private val invites = FakePendingInviteStore()
    private val disk = Disk()

    private fun adoption(
        source: InstallReferrerSource?,
        sessionStore: InMemorySessionStore = InMemorySessionStore(),
        store: PendingInviteStore = invites,
    ) = DefaultInstallReferrerAdoption(
        sources = setOfNotNull(source),
        pendingInviteStore = store,
        sessionStore = sessionStore,
        systemClock = FakeSystemClock(NOW_SECONDS * 1000),
        preferenceDataStoreFactory = disk,
    )

    private fun play(referrer: String, click: Long = NOW_SECONDS - 600) = Source { ReferrerResult.Play(referrer, click) }

    @Test
    fun `an invitation in the referrer is opened, as a link would be`() = runTest {
        adoption(play("utm_source=x&spiral_invite=$TOKEN")).adopt()
        assertThat(invites.openedTokens).containsExactly(TOKEN)
    }

    @Test
    fun `Play is asked once per install, whatever it said`() = runTest {
        val source = play("utm_source=google-play&utm_medium=organic")
        adoption(source).adopt()
        adoption(source).adopt()
        assertThat(source.reads).isEqualTo(1)
        assertThat(invites.openedTokens).isEmpty()
    }

    @Test
    fun `a referrer Play can't give is not asked for again`() = runTest {
        val source = Source { ReferrerResult.NotSupported }
        adoption(source).adopt()
        adoption(source).adopt()
        assertThat(source.reads).isEqualTo(1)
    }

    @Test
    fun `a passing failure, or no answer in ten seconds, asks again on the next launch`() = runTest {
        val source = Source { ReferrerResult.TransientFailure }
        adoption(source).adopt()
        source.answer = { awaitCancellation() }
        adoption(source).adopt()
        source.answer = { ReferrerResult.Play("spiral_invite=$TOKEN", 0) }
        adoption(source).adopt()
        assertThat(source.reads).isEqualTo(3)
        assertThat(invites.openedTokens).containsExactly(TOKEN)
    }

    @Test
    fun `with a session, Play isn't asked, and never will be`() = runTest {
        val source = play("spiral_invite=$TOKEN")
        adoption(source, InMemorySessionStore(listOf(aSessionData()))).adopt()
        adoption(source).adopt()
        assertThat(source.reads).isEqualTo(0)
        assertThat(invites.openedTokens).isEmpty()
    }

    @Test
    fun `an invitation opened first wins`() = runTest {
        invites.pending.value = PendingInvite("FirstOne")
        adoption(play("spiral_invite=$TOKEN")).adopt()
        assertThat(invites.openedTokens).isEmpty()
        assertThat(invites.pending.value).isEqualTo(PendingInvite("FirstOne"))
    }

    @Test
    fun `a tap older than seven days is stale`() = runTest {
        adoption(play("spiral_invite=$TOKEN", click = NOW_SECONDS - 7 * 24 * 3600)).adopt()
        assertThat(invites.openedTokens).isEmpty()
    }

    @Test
    fun `the build without Play reads nothing`() = runTest {
        adoption(source = null).adopt()
        assertThat(invites.openedTokens).isEmpty()
    }

    @Test
    fun `the token is in no log line`() = runTest {
        adoption(play("spiral_invite=$TOKEN")).adopt()
        assertThat(logs).isNotEmpty()
        logs.forEach { assertThat(it).doesNotContain(TOKEN) }
        assertThat(ReferrerResult.Play("spiral_invite=$TOKEN", 1).toString()).doesNotContain(TOKEN)
    }

    @Test
    fun `an invitation that couldn't be opened is asked for again, and nothing is lost`() = runTest {
        val source = play("spiral_invite=$TOKEN")
        val failing = object : PendingInviteStore by invites {
            var fails = true
            override suspend fun open(token: String): Boolean {
                if (fails) throw IOException("disk full")
                return invites.open(token)
            }
        }
        val failure = try {
            adoption(source, store = failing).adopt()
            null
        } catch (e: IOException) {
            e
        }
        assertThat(failure).isNotNull()
        failing.fails = false
        adoption(source, store = failing).adopt()
        assertThat(source.reads).isEqualTo(2)
        assertThat(invites.openedTokens).containsExactly(TOKEN)
    }

    @Test
    fun `an invitation already opened from the referrer is read again harmlessly`() = runTest {
        // A process killed between the opening and the flag: the next launch asks Play again
        invites.pending.value = PendingInvite(TOKEN)
        val source = play("spiral_invite=$TOKEN")
        adoption(source).adopt()
        adoption(source).adopt()
        assertThat(source.reads).isEqualTo(1)
        assertThat(invites.openedTokens).isEmpty()
        assertThat(invites.pending.value).isEqualTo(PendingInvite(TOKEN))
    }

    @Test
    fun `the start screen may wait on the install's first launch only`() = runTest {
        val source = Source { ReferrerResult.TransientFailure }
        assertThat(adoption(source).claimFirstLaunchHold()).isTrue()
        assertThat(adoption(source).claimFirstLaunchHold()).isFalse()
        assertThat(adoption(source).claimFirstLaunchHold()).isFalse()
    }

    // With the real store: its rules decide what becomes of the referrer's invitation

    private val lookupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun cancelLookups() = lookupScope.cancel()

    private class SignIn(override val isInProgress: Boolean) : OAuthRequest {
        override val isWaiting = isInProgress
        override fun onStrayCallback() = Unit
    }

    private fun realStore(sessionStore: InMemorySessionStore, signIn: Boolean) = DefaultPendingInviteStore(
        preferenceDataStoreFactory = FakePreferenceDataStoreFactory(),
        inviteLookupService = { InviteLookup.Valid(InviteLookup.Inviter("Ann", "@ann:spiral.md")) },
        sessionStore = sessionStore,
        signInRequest = SignIn(signIn),
        appCoroutineScope = lookupScope,
    )

    @Test
    fun `an answer that comes during a sign-in is offered, never written over it`() = runTest {
        val sessionStore = InMemorySessionStore()
        val store = realStore(sessionStore, signIn = true)
        adoption(play("spiral_invite=$TOKEN"), sessionStore, store).adopt()
        val offered = withContext(Dispatchers.Default) { withTimeout(5_000) { store.offered.filterNotNull().first() } }
        assertThat(offered.token).isEqualTo(TOKEN)
        assertThat(store.pending.first()).isNull()
    }

    @Test
    fun `a session that starts while Play answers adopts nothing`() = runTest {
        val sessionStore = InMemorySessionStore()
        val store = realStore(sessionStore, signIn = false)
        val source = Source {
            sessionStore.addSession(aSessionData())
            ReferrerResult.Play("spiral_invite=$TOKEN", 0)
        }
        adoption(source, sessionStore, store).adopt()
        assertThat(store.pending.first()).isNull()
        assertThat(store.offered.value).isNull()
    }

    private companion object {
        const val TOKEN = "Qz8Hf72Kd91"
        const val NOW_SECONDS = 1_764_000_000L
    }
}
