/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.logout.impl.spiral

import androidx.activity.ComponentActivity
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bumble.appyx.core.modality.BuildContext
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.logout.impl.LogoutNode
import io.element.android.features.logout.impl.LogoutPresenter
import io.element.android.features.logout.impl.R
import io.element.android.features.logout.impl.createLogoutPresenter
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.encryption.BackupUploadState
import io.element.android.libraries.matrix.api.encryption.RecoveryState
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import io.element.android.libraries.matrix.api.spiral.SignOutUnreachableException
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState
import io.element.android.libraries.matrix.api.spiral.presence.SpiralUserPresence
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test

/** The sign-out's page whole, Element's presenter and all, of an app that can't learn whether another device could confirm this one. */
class SignOutOpenedOfflineTest : RobolectricTest() {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    private val signedOut = mutableListOf<Boolean>()
    private var dismissed = 0
    private var asksOfTheServer = 0

    /** What the server does with a request now; offline it fails after the SDK's tries. */
    private var server: suspend () -> Unit = ::offline

    /** How long the app was closed or out of sight, beside the time of the test. */
    private var away = 0L

    /** Added to [away] while the page is out: how long the app was closed this time. */
    private var goneFor = 0L

    /** The sign-out's own request finds no server either, unless the person leaves all the same. */
    private var isSignOutUnreachable = false

    /** The screen the page is on: seen, or behind the lock. */
    private lateinit var screen: LifecycleRegistry

    /** What the check of one's own devices learns once the server is there; it is made when it is asked for. */
    private var devicesSaid: () -> Unit = {}
    private val encryption = FakeEncryptionService(checkDevicesToVerifyAgainstNowLambda = { devicesSaid() })

    private suspend fun offline() {
        delay(2_000)
        throw ClientException.Generic("error sending request for url (…)", null)
    }

    @Test
    fun `offline all along - asked after ten seconds, with the sentence, and Sign out anyway leaves without another question`() = page {
        mainClock.advanceTimeBy(9_800)
        assertShown(QUESTION to false, SENTENCE to false, ERROR to false)
        mainClock.advanceTimeBy(400)
        assertShown(QUESTION to true, SENTENCE to true, ERROR to false)
        clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true)
        mainClock.advanceTimeBy(1_000)
        assertThat(signedOut).containsExactly(true)
        assertShown(QUESTION to false, ONLY_DEVICE to false)
        assertThat(dismissed).isEqualTo(0)
    }

    @Test
    fun `offline all along - Cancel stays signed in`() = page {
        mainClock.advanceTimeBy(10_200)
        clickOn(CommonStrings.action_cancel, inDialog = true)
        assertThat(dismissed).isEqualTo(1)
        assertThat(signedOut).isEmpty()
    }

    @Test
    fun `a server that hangs is no answer, one that refuses is`() {
        server = { awaitCancellation() }
        page {
            mainClock.advanceTimeBy(10_200)
            assertShown(QUESTION to true, SENTENCE to true, ERROR to false)
        }
        server = { throw ClientException.MatrixApi(ErrorKind.Forbidden, "M_FORBIDDEN", "no", null) }
        page {
            mainClock.advanceTimeBy(10_200)
            assertShown(QUESTION to false, ERROR to true)
        }
    }

    @Test
    fun `a slow server isn't called unreachable, and its answer within the wait brings Element's own warning`() {
        server = { delay(4_000) }
        page {
            mainClock.advanceTimeBy(8_900)
            assertShown(QUESTION to false, ONLY_DEVICE to false)
            know(hasOther = false)
            mainClock.advanceTimeBy(500)
            assertShown(QUESTION to false, ONLY_DEVICE to true)
        }
        page {
            mainClock.advanceTimeBy(10_200)
            assertShown(QUESTION to false, ERROR to true)
        }
    }

    @Test
    fun `the connection comes back during the wait - the check is made at once, and nothing of the server is said`() {
        for ((hasOther, wanted) in listOf(false to ONLY_DEVICE, true to CONFIRMATION)) {
            server = ::offline
            devicesSaid = { know(hasOther) }
            page {
                mainClock.advanceTimeBy(5_000)
                server = {}
                mainClock.advanceTimeBy(4_000)
                assertShown(wanted to true, QUESTION to false, SENTENCE to false)
                mainClock.advanceTimeBy(20_000)
                assertShown(wanted to true, QUESTION to false)
            }
        }
    }

    @Test
    fun `back under the question - it stays as it is, and the answer meets what the app knows by then`() {
        for ((hasOther, recovery) in listOf(false to RecoveryState.DISABLED, false to RecoveryState.WAITING_FOR_SYNC, true to RecoveryState.WAITING_FOR_SYNC)) {
            signedOut.clear()
            server = ::offline
            devicesSaid = { know(hasOther, recovery) }
            page {
                mainClock.advanceTimeBy(10_200)
                server = {}
                mainClock.advanceTimeBy(6_000)
                assertShown(QUESTION to true, SENTENCE to true, ONLY_DEVICE to false)
                clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true)
                // A recovery key nobody knows of is waited for a little longer
                mainClock.advanceTimeBy(5_500)
                assertShown(QUESTION to false, ONLY_DEVICE to !hasOther)
                assertWithMessage("$hasOther").that(signedOut).isEqualTo(if (hasOther) listOf(true) else emptyList())
            }
        }
    }

    @Test
    fun `known to be the only device, and offline since - its warning as soon as the server hasn't answered, not the question`() {
        know(hasOther = false, recovery = RecoveryState.WAITING_FOR_SYNC)
        page {
            mainClock.advanceTimeBy(1_800)
            assertShown(ONLY_DEVICE to false)
            mainClock.advanceTimeBy(700)
            assertShown(ONLY_DEVICE to true, QUESTION to false, ERROR to false)
            clickOn(SpiralStrings.screen_signout_confirmation_dialog_submit_spiral, inDialog = true)
            mainClock.advanceTimeBy(1_000)
            assertThat(signedOut).containsExactly(false)
        }
    }

    @Test
    fun `known at once - Element's own, and the server is asked nothing`() {
        know(hasOther = true)
        page {
            mainClock.advanceTimeBy(1_000)
            assertShown(CONFIRMATION to true, QUESTION to false)
            assertThat(asksOfTheServer).isEqualTo(0)
        }
    }

    @Test
    fun `a recreated page goes on with the same wait, and then with the same question`() = page { recreate ->
        mainClock.advanceTimeBy(6_000)
        recreate()
        mainClock.advanceTimeBy(3_500)
        assertShown(QUESTION to false)
        mainClock.advanceTimeBy(1_000)
        assertShown(QUESTION to true, SENTENCE to true)
        recreate()
        mainClock.advanceTimeBy(300)
        assertShown(QUESTION to true, SENTENCE to true)
    }

    @Test
    fun `a page recreated at the end of the wait hears a slow server out`() {
        server = { delay(4_000) }
        page { recreate ->
            mainClock.advanceTimeBy(9_000)
            recreate()
            // Heard anew, for what was heard before counts no more
            mainClock.advanceTimeBy(1_200)
            assertShown(QUESTION to false, ERROR to false)
            mainClock.advanceTimeBy(3_500)
            assertShown(QUESTION to false, ERROR to true)
        }
    }

    @Test
    fun `the only device, with the server there and slow to tell of the recovery key - the whole wait, and a warning that then stays`() {
        server = {}
        know(hasOther = false, recovery = RecoveryState.WAITING_FOR_SYNC)
        page {
            mainClock.advanceTimeBy(9_800)
            assertShown(ONLY_DEVICE to false, QUESTION to false)
            mainClock.advanceTimeBy(400)
            assertShown(ONLY_DEVICE to true)
        }
        // Back under the warning: nothing changes under a finger
        server = ::offline
        know(hasOther = false, recovery = RecoveryState.WAITING_FOR_SYNC)
        page {
            mainClock.advanceTimeBy(3_000)
            assertShown(ONLY_DEVICE to true)
            server = {}
            mainClock.advanceTimeBy(10_000)
            assertShown(ONLY_DEVICE to true, QUESTION to false)
        }
    }

    @Test
    fun `back under the question, the only device learnt, and gone again - its warning all the same`() {
        devicesSaid = { know(hasOther = false, recovery = RecoveryState.WAITING_FOR_SYNC) }
        page {
            mainClock.advanceTimeBy(10_200)
            server = {}
            mainClock.advanceTimeBy(5_500)
            server = ::offline
            mainClock.advanceTimeBy(6_000)
            assertShown(QUESTION to true, ONLY_DEVICE to false)
            clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true)
            mainClock.advanceTimeBy(500)
            assertShown(ONLY_DEVICE to true, QUESTION to false)
            assertThat(signedOut).isEmpty()
        }
    }

    @Test
    fun `back under the question, and the devices not learnt in time - out, as they chose`() = page {
        mainClock.advanceTimeBy(10_200)
        server = {}
        mainClock.advanceTimeBy(5_500)
        clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true)
        mainClock.advanceTimeBy(4_800)
        assertThat(signedOut).isEmpty()
        mainClock.advanceTimeBy(400)
        assertThat(signedOut).containsExactly(true)
    }

    @Test
    fun `an answer from before the lock counts no more - the server is heard anew`() = page {
        mainClock.advanceTimeBy(10_200)
        server = {}
        mainClock.advanceTimeBy(5_500)
        screen.currentState = Lifecycle.State.CREATED
        server = ::offline
        mainClock.advanceTimeBy(30_000)
        screen.currentState = Lifecycle.State.RESUMED
        mainClock.advanceTimeBy(100)
        clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true)
        mainClock.advanceTimeBy(1_500)
        assertThat(signedOut).isEmpty()
        // No server: out at once, not after the whole check
        mainClock.advanceTimeBy(1_000)
        assertThat(signedOut).containsExactly(true)
    }

    @Test
    fun `back while the phone was locked, and tapped right after - the only device is still warned`() = page {
        mainClock.advanceTimeBy(13_000)
        screen.currentState = Lifecycle.State.CREATED
        server = { delay(500) }
        devicesSaid = { know(hasOther = false) }
        mainClock.advanceTimeBy(30_000)
        screen.currentState = Lifecycle.State.RESUMED
        mainClock.advanceTimeBy(100)
        clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true)
        mainClock.advanceTimeBy(2_000)
        assertThat(signedOut).isEmpty()
        assertShown(ONLY_DEVICE to true)
    }

    @Test
    fun `the question, the warning and the error an hour later - a wait of its own`() {
        for (shown in listOf(QUESTION, ONLY_DEVICE, ERROR)) {
            away = 0
            server = if (shown == ERROR) suspend {} else ::offline
            if (shown == ONLY_DEVICE) know(hasOther = false, recovery = RecoveryState.WAITING_FOR_SYNC)
            page { recreate ->
                mainClock.advanceTimeBy(10_200)
                assertShown(shown to true)
                // Just recreated, it stays
                recreate()
                assertShown(shown to true)
                goneFor = 3_600_000
                recreate()
                assertShown(QUESTION to false, ONLY_DEVICE to false, ERROR to false)
                mainClock.advanceTimeBy(10_300)
                assertShown(shown to true)
            }
        }
    }

    // Every moment against every action (operator, 2026-12-23)
    @Test
    fun `tapped twice, Sign out anyway signs out once`() = page {
        mainClock.advanceTimeBy(10_200)
        repeat(2) { clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true) }
        mainClock.advanceTimeBy(1_000)
        assertThat(signedOut).containsExactly(true)
    }

    @Test
    fun `Cancel while it waits leaves the sign-out`() = page {
        mainClock.advanceTimeBy(3_000)
        clickOn(CommonStrings.action_cancel, inDialog = true)
        assertThat(dismissed).isEqualTo(1)
        assertThat(signedOut).isEmpty()
    }

    @Test
    fun `back and gone again, with nothing learnt - the question`() = page {
        mainClock.advanceTimeBy(4_000)
        server = {}
        mainClock.advanceTimeBy(2_500)
        server = ::offline
        mainClock.advanceTimeBy(3_800)
        assertShown(QUESTION to true, SENTENCE to true, ERROR to false)
    }

    @Test
    fun `closed while it waits and opened an hour later - a wait of its own`() = page { recreate ->
        mainClock.advanceTimeBy(6_000)
        goneFor = 3_600_000
        recreate()
        mainClock.advanceTimeBy(9_500)
        assertShown(QUESTION to false)
        mainClock.advanceTimeBy(600)
        assertShown(QUESTION to true)
    }

    @Test
    fun `closed while it checks once more - asked again, and never signed out by itself`() = page { recreate ->
        mainClock.advanceTimeBy(10_200)
        server = {}
        mainClock.advanceTimeBy(6_000)
        clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true)
        mainClock.advanceTimeBy(1_000)
        assertShown(QUESTION to false)
        recreate()
        mainClock.advanceTimeBy(20_000)
        assertThat(signedOut).isEmpty()
        assertShown(QUESTION to true, SENTENCE to true)
    }

    @Test
    fun `behind a locked screen the server is asked nothing, and nobody is told anything of it`() = page {
        mainClock.advanceTimeBy(1_000)
        screen.currentState = Lifecycle.State.CREATED
        val asked = asksOfTheServer
        away = 60_000
        mainClock.advanceTimeBy(20_000)
        assertThat(asksOfTheServer).isEqualTo(asked)
        assertShown(QUESTION to false, ERROR to false)
        screen.currentState = Lifecycle.State.RESUMED
        mainClock.advanceTimeBy(9_500)
        assertShown(QUESTION to false)
        mainClock.advanceTimeBy(1_000)
        assertShown(QUESTION to true)

        screen.currentState = Lifecycle.State.CREATED
        val underTheQuestion = asksOfTheServer
        mainClock.advanceTimeBy(60_000)
        assertThat(asksOfTheServer).isEqualTo(underTheQuestion)
        screen.currentState = Lifecycle.State.RESUMED
        mainClock.advanceTimeBy(5_000)
        assertThat(asksOfTheServer).isGreaterThan(underTheQuestion)
        assertShown(QUESTION to true)
    }

    @Test
    fun `unlocked just before the wait ends, with no answer heard yet - the server is heard first`() {
        server = { delay(3_000) }
        page {
            mainClock.advanceTimeBy(1_000)
            screen.currentState = Lifecycle.State.CREATED
            mainClock.advanceTimeBy(8_500)
            screen.currentState = Lifecycle.State.RESUMED
            mainClock.advanceTimeBy(1_500)
            assertShown(QUESTION to false, ERROR to false)
            mainClock.advanceTimeBy(3_000)
            assertShown(QUESTION to false, ERROR to true)
        }
    }

    @Test
    fun `the only device, offline to the end - its warning, then the question without the sentence, and out or back`() {
        for (leaves in listOf(true, false)) {
            signedOut.clear()
            isSignOutUnreachable = true
            know(hasOther = false, recovery = RecoveryState.WAITING_FOR_SYNC)
            page {
                mainClock.advanceTimeBy(10_200)
                clickOn(SpiralStrings.screen_signout_confirmation_dialog_submit_spiral, inDialog = true)
                mainClock.advanceTimeBy(1_000)
                assertShown(QUESTION to true, SENTENCE to false, ONLY_DEVICE to false)
                clickOn(if (leaves) SpiralStrings.screen_signout_server_unreachable_submit_spiral else CommonStrings.action_cancel, inDialog = true)
                mainClock.advanceTimeBy(1_000)
                assertThat(signedOut).isEqualTo(if (leaves) listOf(false, true) else listOf(false))
                assertThat(dismissed).isEqualTo(if (leaves) 0 else 1)
                assertShown(QUESTION to !leaves)
            }
        }
    }

    /** Back online while a question or a warning stands: the newest keys go to the backup first, whatever is tapped. */
    @Test
    fun `back under the question or the warning, and the keys still backed up - nobody is out before they are`() {
        val isBackingUp = MutableStateFlow<BackupUploadState>(BackupUploadState.Done)
        encryption.givenWaitForBackupUploadSteadyStateFlow(isBackingUp)
        for (isOnlyDevice in listOf(false, true)) {
            server = ::offline
            isBackingUp.value = BackupUploadState.Done
            if (isOnlyDevice) know(hasOther = false, recovery = RecoveryState.WAITING_FOR_SYNC)
            page {
                mainClock.advanceTimeBy(10_200)
                assertShown(QUESTION to !isOnlyDevice, ONLY_DEVICE to isOnlyDevice)
                server = {}
                know(hasOther = !isOnlyDevice, recovery = RecoveryState.ENABLED)
                isBackingUp.value = BackupUploadState.Uploading(backedUpCount = 1, totalCount = 3)
                mainClock.advanceTimeBy(6_000)
                clickOn(
                    if (isOnlyDevice) {
                        SpiralStrings.screen_signout_confirmation_dialog_submit_spiral
                    } else {
                        SpiralStrings.screen_signout_server_unreachable_submit_spiral
                    },
                    inDialog = true,
                )
                mainClock.advanceTimeBy(1_000)
                assertThat(signedOut).isEmpty()
                assertShown(QUESTION to false, ONLY_DEVICE to false, BACKING_UP to true)
            }
        }
    }

    /** A backup that waits for a connection that never comes would hold them for ever. */
    @Test
    fun `the keys wait to be backed up and the server isn't there - out, as they chose`() {
        val isBackingUp = MutableStateFlow<BackupUploadState>(BackupUploadState.Done)
        encryption.givenWaitForBackupUploadSteadyStateFlow(isBackingUp)
        page {
            mainClock.advanceTimeBy(10_200)
            isBackingUp.value = BackupUploadState.Waiting
            mainClock.advanceTimeBy(1_000)
            clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true)
            mainClock.advanceTimeBy(6_000)
            assertThat(signedOut).containsExactly(true)
        }
    }

    private fun know(hasOther: Boolean, recovery: RecoveryState = RecoveryState.DISABLED) {
        encryption.recoveryStateStateFlow.value = recovery
        encryption.hasDevicesToVerifyAgainst.value = AsyncData.Success(hasOther)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertShown(vararg words: Pair<Int, Boolean>) = words.forEach { (word, isShown) ->
        val text = activity!!.getString(word)
        assertWithMessage(text).that(onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()).isEqualTo(isShown)
    }

    private fun page(test: AndroidComposeUiTest<ComponentActivity>.(recreate: () -> Unit) -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        val client = FakeMatrixClient(
            encryptionService = encryption,
            spiral = FakeSpiralClient(presence = object : SpiralPresenceService {
                override suspend fun getPresence(userId: UserId): Result<SpiralUserPresence> {
                    asksOfTheServer++
                    return try {
                        server()
                        Result.success(SpiralUserPresence(userId, SpiralPresenceState.ONLINE, null, null, null, null))
                    } catch (failure: ClientException) {
                        Result.failure(failure)
                    }
                }

                override suspend fun setOwnPresence(state: SpiralPresenceState, immediate: Boolean): Result<Unit> = lambdaError()
            }),
        ).apply {
            logoutLambda = { ignoreSdkError, _ ->
                signedOut += ignoreSdkError
                if (isSignOutUnreachable && !ignoreSdkError) throw SignOutUnreachableException()
            }
        }
        var registry by mutableStateOf(SaveableStateRegistry(restoredValues = null) { true })
        val node = {
            LogoutNode(
                buildContext = BuildContext.root(null),
                plugins = listOf(LogoutNode.Inputs(removeOnceKeysAreBackedUp = false), Dismissed()),
                presenterFactory = object : LogoutPresenter.Factory {
                    override fun create(removeOnceKeysAreBackedUp: Boolean) = createLogoutPresenter(client, encryption)
                },
                signOutWaitPresenter = SignOutWaitPresenter(client, encryption) { mainClock.currentTime + away },
            )
        }
        var shown by mutableStateOf(node())
        // Taken out and put back at one place in the composition: what was saved is found by it
        var isThere by mutableStateOf(true)
        var gone = 0
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        screen = owner.lifecycle
        screen.currentState = Lifecycle.State.RESUMED
        setContent {
            if (isThere) {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry, LocalLifecycleOwner provides owner) { shown.View(Modifier) }
                DisposableEffect(Unit) { onDispose { gone++ } }
            }
        }
        test {
            val saved = registry.performSave()
            val before = gone
            isThere = false
            Snapshot.sendApplyNotifications()
            mainClock.advanceTimeBy(100)
            assertThat(gone).isEqualTo(before + 1)
            away += goneFor
            goneFor = 0
            registry = SaveableStateRegistry(restoredValues = saved) { true }
            shown = node()
            isThere = true
            Snapshot.sendApplyNotifications()
            mainClock.advanceTimeBy(100)
        }
        encryption.hasDevicesToVerifyAgainst.value = AsyncData.Uninitialized
        encryption.recoveryStateStateFlow.value = RecoveryState.UNKNOWN
        devicesSaid = {}
    }

    private inner class Dismissed : LogoutNode.Callback {
        override fun onDismiss() {
            dismissed++
        }

        override fun onGenerateRecoveryKey(isReplacingExistingKey: Boolean) = lambdaError()

        override fun onCheckRecoveryKey() = lambdaError()

        override fun onOpenSecureBackupSettings() = lambdaError()
    }

    private companion object {
        val QUESTION = SpiralStrings.screen_signout_server_unreachable_title_spiral
        val SENTENCE = SpiralStrings.screen_signout_server_unreachable_only_device_spiral
        val ERROR = CommonStrings.error_unknown
        val BACKING_UP = R.string.screen_signout_key_backup_ongoing_title
        val ONLY_DEVICE = R.string.screen_signout_recovery_disabled_title
        val CONFIRMATION = SpiralStrings.screen_signout_confirmation_dialog_content_spiral
    }
}
