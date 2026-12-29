/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import app.cash.turbine.ReceiveTurbine
import com.google.common.truth.Truth.assertThat
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfileEvent
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfilePresenter
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfileState
import io.element.android.features.preferences.impl.user.editprofile.FakeEditUserProfileNavigator
import io.element.android.libraries.androidutils.file.OutgoingFiles
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.matrix.ui.media.AvatarAction
import io.element.android.libraries.mediapickers.test.FakePickerProvider
import io.element.android.libraries.mediaupload.test.FakeMediaOptimizationConfigProvider
import io.element.android.libraries.mediaupload.test.FakeMediaPreProcessor
import io.element.android.libraries.permissions.test.FakePermissionsPresenter
import io.element.android.libraries.permissions.test.FakePermissionsPresenterFactory
import io.element.android.libraries.spiralrules.profile.FeedBio
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.fake.FakeTemporaryUriDeleter
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The bio beside the name and the picture: one Save, one question on the way out. */
class EditUserProfileBioTest : RobolectricTest() {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private var closed = 0
    private var setName: Result<Unit> = Result.success(Unit)
    private lateinit var client: FakeMatrixClient

    private suspend fun edit(server: BioServer, block: suspend ReceiveTurbine<EditUserProfileState>.(EditUserProfileState) -> Unit) {
        val client = FakeMatrixClient(
            spiral = server.client,
        )
        client.givenSetDisplayNameResult(setName)
        this.client = client
        val presenter = EditUserProfilePresenter(
            matrixUser = aMatrixUser(displayName = "Ann", avatarUrl = "mxc://a/b"),
            navigator = FakeEditUserProfileNavigator { closed++ },
            matrixClient = client,
            mediaPickerProvider = FakePickerProvider(),
            mediaPreProcessor = FakeMediaPreProcessor(),
            outgoingFiles = OutgoingFiles(temporaryFolder.root),
            temporaryUriDeleter = FakeTemporaryUriDeleter {},
            mediaOptimizationConfigProvider = FakeMediaOptimizationConfigProvider(),
            permissionsPresenterFactory = FakePermissionsPresenterFactory(FakePermissionsPresenter()),
            bioPresenter = ProfileBioPresenter(client),
        )
        presenter.test {
            block(awaitState { it.bio.field != ProfileBioField.Loading })
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun ReceiveTurbine<EditUserProfileState>.awaitState(predicate: (EditUserProfileState) -> Boolean) =
        consumeItemsUntilPredicate(predicate = predicate).last()

    private suspend fun ReceiveTurbine<EditUserProfileState>.typeBio(state: EditUserProfileState, bio: String): EditUserProfileState {
        state.bio.text.setTextAndPlaceCursorAtEnd(bio)
        return awaitState { it.bio.didChange }
    }

    @Test
    fun `a changed bio alone can be saved, and nothing else is sent`() = runTest {
        val server = BioServer(bio = Result.success("Gardener"))
        edit(server) { loaded ->
            assertThat(loaded.saveButtonEnabled).isFalse()
            val typed = typeBio(loaded, "Hiker")
            assertThat(typed.saveButtonEnabled).isTrue()
            typed.eventSink(EditUserProfileEvent.Save)
            awaitState { it.saveAction is AsyncAction.Success }
        }
        assertThat(server.writes).containsExactly("set Hiker")
        assertThat(client.setDisplayNameCalled).isFalse()
        assertThat(client.removeAvatarCalled).isFalse()
    }

    @Test
    fun `the name, the picture and the bio are saved together`() = runTest {
        val server = BioServer()
        edit(server) { loaded ->
            loaded.displayName.setTextAndPlaceCursorAtEnd("Anna")
            loaded.eventSink(EditUserProfileEvent.HandleAvatarAction(AvatarAction.Remove))
            awaitState { it.userAvatarUrl == null }
            typeBio(loaded, "Hiker").eventSink(EditUserProfileEvent.Save)
            awaitState { it.saveAction is AsyncAction.Success }
        }
        assertThat(client.setDisplayNameCalled).isTrue()
        assertThat(client.removeAvatarCalled).isTrue()
        assertThat(server.writes).containsExactly("set Hiker")
    }

    @Test
    fun `a bio that failed to load is never written, and the name still saves`() = runTest {
        val server = BioServer(bio = BioServer.failure)
        edit(server) { failed ->
            assertThat(failed.saveButtonEnabled).isFalse()
            failed.displayName.setTextAndPlaceCursorAtEnd("Anna")
            awaitState { it.saveButtonEnabled }.eventSink(EditUserProfileEvent.Save)
            awaitState { it.saveAction is AsyncAction.Success }
        }
        assertThat(client.setDisplayNameCalled).isTrue()
        assertThat(server.writes).isEmpty()
    }

    @Test
    fun `an untouched longer bio holds back no name, a changed one that is too long does`() = runTest {
        val long = "a".repeat(FeedBio.MAX_LENGTH + 1)
        edit(BioServer(bio = Result.success(long))) { loaded ->
            loaded.displayName.setTextAndPlaceCursorAtEnd("Anna")
            awaitState { it.saveButtonEnabled }
            // Not through the field, which stops at the limit
            loaded.bio.text.setTextAndPlaceCursorAtEnd(long + "b")
            assertThat(awaitState { it.bio.didChange }.saveButtonEnabled).isFalse()
        }
    }

    @Test
    fun `a failed bio keeps the page with its text, to be saved again`() = runTest {
        val server = BioServer(bio = Result.success("Gardener"), write = BioServer.failure)
        edit(server) { loaded ->
            typeBio(loaded, "Hiker").eventSink(EditUserProfileEvent.Save)
            val failed = awaitState { it.saveAction is AsyncAction.Failure }
            assertThat(failed.saveAction.errorOrNull()).isInstanceOf(ProfileBioSaveException::class.java)
            failed.eventSink(EditUserProfileEvent.CloseDialog)
            val again = awaitState { it.saveAction is AsyncAction.Uninitialized }
            assertThat(again.bio.text.text.toString()).isEqualTo("Hiker")
            assertThat(again.saveButtonEnabled).isTrue()
        }
    }

    @Test
    fun `a failed name is told as the name's, and the bio saved beside it isn't sent again`() = runTest {
        val server = BioServer()
        setName = Result.failure(AN_EXCEPTION)
        edit(server) { loaded ->
            loaded.displayName.setTextAndPlaceCursorAtEnd("Anna")
            typeBio(loaded, "Hiker").eventSink(EditUserProfileEvent.Save)
            val failed = awaitState { it.saveAction is AsyncAction.Failure }
            assertThat(failed.saveAction.errorOrNull()).isEqualTo(AN_EXCEPTION)
            failed.eventSink(EditUserProfileEvent.CloseDialog)
            client.givenSetDisplayNameResult(Result.success(Unit))
            awaitState { it.saveAction is AsyncAction.Uninitialized }.eventSink(EditUserProfileEvent.Save)
            awaitState { it.saveAction is AsyncAction.Success }
        }
        assertThat(server.writes).containsExactly("set Hiker")
    }

    @Test
    fun `leaving with a changed bio asks first, and leaving without one doesn't`() = runTest {
        edit(BioServer(bio = Result.success("Gardener"))) { loaded ->
            typeBio(loaded, "Hiker").eventSink(EditUserProfileEvent.Exit)
            awaitState { it.saveAction == AsyncAction.ConfirmingCancellation }
            assertThat(closed).isEqualTo(0)
        }
        edit(BioServer(bio = Result.success("Gardener"))) { loaded ->
            loaded.eventSink(EditUserProfileEvent.Exit)
            assertThat(closed).isEqualTo(1)
        }
    }
}
