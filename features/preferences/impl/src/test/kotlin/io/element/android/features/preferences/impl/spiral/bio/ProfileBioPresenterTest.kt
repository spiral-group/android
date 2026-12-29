/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import app.cash.turbine.ReceiveTurbine
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.spiralrules.profile.FeedBio
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** `UserDetailsEditScreenBioTests.swift`. */
class ProfileBioPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private fun presenter(server: BioServer) = ProfileBioPresenter(FakeMatrixClient(spiral = server.client))

    private suspend fun ReceiveTurbine<ProfileBioState>.awaitState(predicate: (ProfileBioState) -> Boolean) =
        consumeItemsUntilPredicate(predicate = predicate).last()

    private suspend fun ReceiveTurbine<ProfileBioState>.awaitLoaded(saved: String?) = awaitState { it.field == ProfileBioField.Loaded(saved) }

    private suspend fun ReceiveTurbine<ProfileBioState>.type(state: ProfileBioState, text: String): ProfileBioState {
        state.text.setTextAndPlaceCursorAtEnd(text)
        return awaitState { it.didChange }
    }

    @Test
    fun `the bio has its place from the first frame, and none once the server doesn't allow it`() = runTest {
        val server = BioServer(canSet = Result.success(false), bio = Result.success("Hi"))
        presenter(server).test {
            assertThat(awaitItem().field).isEqualTo(ProfileBioField.Loading)
            assertThat(awaitItem().field).isEqualTo(ProfileBioField.Unavailable)
        }
        assertThat(server.calls).containsExactly("canSet")
    }

    @Test
    fun `a failed check shows no field, and the next opening checks again`() = runTest {
        val server = BioServer(canSet = BioServer.failure, bio = Result.success("Hi"))
        presenter(server).test { awaitState { it.field == ProfileBioField.Unavailable } }
        server.canSet = Result.success(true)
        presenter(server).test { awaitLoaded("Hi") }
        assertThat(server.calls).containsExactly("canSet", "canSet", "get").inOrder()
    }

    @Test
    fun `the bio loads into the field, an unset one as an empty field, and neither is a change`() = runTest {
        listOf("Gardener", null).forEach { bio ->
            presenter(BioServer(bio = Result.success(bio))).test {
                val state = awaitLoaded(bio)
                assertThat(state.text.text.toString()).isEqualTo(bio.orEmpty())
                assertThat(state.length).isEqualTo(bio.orEmpty().length)
                assertThat(state.didChange).isFalse()
            }
        }
    }

    @Test
    fun `a failed load is said, is never an empty bio to save, and can be retried`() = runTest {
        val server = BioServer(bio = BioServer.failure)
        presenter(server).test {
            val failed = awaitState { it.field == ProfileBioField.LoadFailed }
            assertThat(failed.didChange).isFalse()
            server.bio = Result.success("Back")
            failed.eventSink(ProfileBioEvent.Retry)
            assertThat(awaitItem().field).isEqualTo(ProfileBioField.Loading)
            val loaded = awaitLoaded("Back")
            assertThat(loaded.text.text.toString()).isEqualTo("Back")
            assertThat(loaded.didChange).isFalse()
        }
        assertThat(server.writes).isEmpty()
    }

    @Test
    fun `what normalises back to the saved bio is no change`() = runTest {
        presenter(BioServer(bio = Result.success("Gardener"))).test {
            val loaded = awaitLoaded("Gardener")
            assertThat(type(loaded, "Gardener and hiker").length).isEqualTo(18)
            loaded.text.setTextAndPlaceCursorAtEnd("  Gardener \n\u200B ")
            assertThat(awaitState { it.length == 8 }.didChange).isFalse()
        }
    }

    @Test
    fun `the limit counts characters as people see them`() = runTest {
        presenter(BioServer()).test {
            val loaded = awaitLoaded(null)
            val full = type(loaded, "\uD83D\uDC69\u200D\uD83D\uDCBB".repeat(FeedBio.MAX_LENGTH))
            assertThat(full.length).isEqualTo(FeedBio.MAX_LENGTH)
            assertThat(full.isTooLongToSave).isFalse()
            loaded.text.setTextAndPlaceCursorAtEnd("я".repeat(FeedBio.MAX_LENGTH + 1))
            assertThat(awaitState { it.length > FeedBio.MAX_LENGTH }.isTooLongToSave).isTrue()
        }
    }

    @Test
    fun `a stored longer bio stays as it is and is not too long to save the rest`() = runTest {
        val long = "a".repeat(FeedBio.MAX_LENGTH + 5)
        presenter(BioServer(bio = Result.success(long))).test {
            val state = awaitLoaded(long)
            assertThat(state.text.text.toString()).isEqualTo(long)
            assertThat(state.length).isEqualTo(FeedBio.MAX_LENGTH + 5)
            assertThat(state.isTooLongToSave).isFalse()
        }
    }

    @Test
    fun `the saved bio is one normalised line, and is then what is loaded`() = runTest {
        val server = BioServer()
        presenter(server).test {
            val typed = type(awaitLoaded(null), "  Hi,\n\nI am Ann \u202Egpj.exe\u202C\u200B  ")
            assertThat(typed.save().isSuccess).isTrue()
            val saved = awaitLoaded("Hi, I am Ann gpj.exe")
            assertThat(saved.text.text.toString()).isEqualTo("Hi, I am Ann gpj.exe")
            assertThat(saved.didChange).isFalse()
        }
        assertThat(server.writes).containsExactly("set Hi, I am Ann gpj.exe")
    }

    @Test
    fun `an emptied bio is removed`() = runTest {
        listOf("", "  \n\u200B ").forEach { emptied ->
            val server = BioServer(bio = Result.success("Gardener"))
            presenter(server).test {
                assertThat(type(awaitLoaded("Gardener"), emptied).save().isSuccess).isTrue()
                assertThat(awaitLoaded(null).didChange).isFalse()
            }
            assertThat(server.writes).containsExactly("delete")
        }
    }

    @Test
    fun `a failed save keeps the text and the change, and says it was the bio`() = runTest {
        val server = BioServer(bio = Result.success("Gardener"), write = BioServer.failure)
        presenter(server).test {
            val typed = type(awaitLoaded("Gardener"), " Hiker")
            assertThat(typed.save().exceptionOrNull()).isInstanceOf(ProfileBioSaveException::class.java)
            expectNoEvents()
            assertThat(typed.text.text.toString()).isEqualTo(" Hiker")
            assertThat(typed.field).isEqualTo(ProfileBioField.Loaded("Gardener"))
        }
    }
}
