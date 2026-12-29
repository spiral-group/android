/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.edit

import android.net.Uri
import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AvatarEdit
import io.element.android.libraries.agents.api.model.EditSchema
import io.element.android.libraries.agents.api.model.TextBounds
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentDetail
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.androidutils.file.OutgoingFiles
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.ui.media.AvatarAction
import io.element.android.libraries.mediapickers.test.FakePickerProvider
import io.element.android.libraries.mediaupload.api.MediaUploadInfo
import io.element.android.libraries.mediaupload.test.FakeMediaOptimizationConfigProvider
import io.element.android.libraries.mediaupload.test.FakeMediaPreProcessor
import io.element.android.libraries.permissions.test.FakePermissionsPresenterFactory
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.fake.FakeTemporaryUriDeleter
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AgentEditPresenterTest : RobolectricTest() {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val store = FakeAgentsStore()
    private val client = FakeMatrixClient()
    private val pickerProvider = FakePickerProvider()
    private val mediaPreProcessor = FakeMediaPreProcessor()
    private val edits = mutableListOf<AgentEdit>()
    private var editResult: AgentsResult<Unit> = AgentsResult.Success(Unit)
    private val repository = FakeAgentsRepository(editAgentResult = { _, edit ->
        edits += edit
        editResult
    })
    private val bounds = TextBounds(min = 1, max = 5)

    private fun givenSchema() = store.givenLoaded(
        AgentsResource.EditSchema(AN_AGENT_ID),
        EditSchema(bounds, TextBounds(1, 64), TextBounds(1, 120), TextBounds(1, 500), TextBounds(1, 500)),
    )

    @Test
    fun `the form opens filled from the tab's card, its name closed until the bounds are known`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(spaces = listOf(anAgentSpace(agents = listOf(anAgentCard(displayName = "Card"))))))
        createAgentEditPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.name).isEqualTo("Card")
            assertThat(state.nameBounds).isInstanceOf(AsyncData.Loading::class.java)
            assertThat(state.canSave).isFalse()
            assertThat(store.shown).containsExactly(AgentsResource.Agent(AN_AGENT_ID), AgentsResource.EditSchema(AN_AGENT_ID))
            // Nothing typed before the bounds are known
            state.eventSink(AgentEditEvent.NameChanged("Typed"))
            assertThat(awaitLast().name).isEqualTo("Card")
            store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(displayName = "Read")))
            givenSchema()
            val read = awaitLast()
            assertThat(read.name).isEqualTo("Read")
            assertThat(read.nameBounds).isEqualTo(AsyncData.Success(bounds))
        }
    }

    @Test
    fun `typed text is cut at the most code points the name may hold, an emoji never in two`() = runTest {
        givenRead()
        createAgentEditPresenter().testOnScreen {
            awaitLast().eventSink(AgentEditEvent.NameChanged("Ann😀😀😀"))
            assertThat(awaitLast().name).isEqualTo("Ann😀😀")
        }
    }

    @Test
    fun `Save is offered for a valid changed name only, compared trimmed`() = runTest {
        givenRead()
        createAgentEditPresenter().testOnScreen {
            assertThat(awaitLast().canSave).isFalse()
            awaitLast().eventSink(AgentEditEvent.NameChanged(" Ann "))
            assertThat(awaitLast().canSave).isFalse()
            awaitLast().eventSink(AgentEditEvent.NameChanged("   "))
            assertThat(awaitLast().canSave).isFalse()
            awaitLast().eventSink(AgentEditEvent.NameChanged("Bo"))
            assertThat(awaitLast().canSave).isTrue()
        }
    }

    @Test
    fun `a new name is sent trimmed, alone, and the page closes`() = runTest {
        givenRead()
        createAgentEditPresenter().testOnScreen {
            awaitLast().eventSink(AgentEditEvent.NameChanged(" Bo "))
            awaitLast().eventSink(AgentEditEvent.Save)
            assertThat(awaitLast().save).isEqualTo(AsyncAction.Success(Unit))
            assertThat(edits).containsExactly(AgentEdit(displayName = "Bo"))
        }
    }

    @Test
    fun `a refused name says why, keeps what was typed and reads the agent again`() = runTest {
        givenRead()
        editResult = AgentsResult.Failure(AgentsError.DisplayNameReserved)
        createAgentEditPresenter().testOnScreen {
            awaitLast().eventSink(AgentEditEvent.NameChanged("Bo"))
            awaitLast().eventSink(AgentEditEvent.Save)
            val state = awaitLast()
            assertThat(((state.save as AsyncAction.Failure).error as AgentEditFailure).reason).isEqualTo(AgentEditFailure.Reason.NameReserved)
            assertThat(state.name).isEqualTo("Bo")
            assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID))
            state.eventSink(AgentEditEvent.ClearError)
            assertThat(awaitLast().save).isEqualTo(AsyncAction.Uninitialized)
        }
    }

    @Test
    fun `another failure says only that it failed`() = runTest {
        givenRead()
        editResult = AgentsResult.Failure(AgentsError.Validation)
        createAgentEditPresenter().testOnScreen {
            awaitLast().eventSink(AgentEditEvent.NameChanged("Bo"))
            awaitLast().eventSink(AgentEditEvent.Save)
            assertThat(((awaitLast().save as AsyncAction.Failure).error as AgentEditFailure).reason).isEqualTo(AgentEditFailure.Reason.Save)
        }
    }

    @Test
    fun `a new picture is uploaded first, and kept for a second try after the save failed`() = runTest {
        givenRead()
        val file = givenPickedFile()
        client.givenUploadMediaResult(Result.success("mxc://spiral.md/new"))
        editResult = AgentsResult.Failure(AgentsError.Transport)
        try {
            createAgentEditPresenter().testOnScreen {
                awaitLast().eventSink(AgentEditEvent.HandleAvatarAction(AvatarAction.ChoosePhoto))
                assertThat(awaitLast().canSave).isTrue()
                awaitLast().eventSink(AgentEditEvent.Save)
                assertThat(awaitLast().save).isInstanceOf(AsyncAction.Failure::class.java)
                awaitLast().eventSink(AgentEditEvent.ClearError)
                editResult = AgentsResult.Success(Unit)
                awaitLast().eventSink(AgentEditEvent.Save)
                assertThat(awaitLast().save).isEqualTo(AsyncAction.Success(Unit))
                assertThat(edits).containsExactly(
                    AgentEdit(avatar = AvatarEdit.Set("mxc://spiral.md/new")),
                    AgentEdit(avatar = AvatarEdit.Set("mxc://spiral.md/new")),
                )
                assertThat(mediaPreProcessor.processCallCount).isEqualTo(1)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun `a picture that couldn't be uploaded sends nothing`() = runTest {
        givenRead()
        val file = givenPickedFile()
        client.givenUploadMediaResult(Result.failure(IllegalStateException()))
        try {
            createAgentEditPresenter().testOnScreen {
                awaitLast().eventSink(AgentEditEvent.HandleAvatarAction(AvatarAction.ChoosePhoto))
                awaitLast().eventSink(AgentEditEvent.Save)
                val state = awaitLast()
                assertThat(((state.save as AsyncAction.Failure).error as AgentEditFailure).reason).isEqualTo(AgentEditFailure.Reason.AvatarUpload)
                assertThat(edits).isEmpty()
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun `removing the picture sends its removal`() = runTest {
        givenRead(avatarUrl = "mxc://spiral.md/old")
        createAgentEditPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.avatarActions).contains(AvatarAction.Remove)
            state.eventSink(AgentEditEvent.HandleAvatarAction(AvatarAction.Remove))
            val removed = awaitLast()
            assertThat(removed.avatarUrl).isNull()
            assertThat(removed.avatarActions).doesNotContain(AvatarAction.Remove)
            removed.eventSink(AgentEditEvent.Save)
            awaitLast()
            assertThat(edits).containsExactly(AgentEdit(avatar = AvatarEdit.Remove))
        }
    }

    @Test
    fun `Back with nothing changed closes, with a change asks first, and asked again discards`() = runTest {
        givenRead()
        createAgentEditPresenter().testOnScreen {
            awaitLast().eventSink(AgentEditEvent.Back)
            assertThat(awaitLast().save).isEqualTo(AsyncAction.Success(Unit))
        }
        createAgentEditPresenter().testOnScreen {
            awaitLast().eventSink(AgentEditEvent.NameChanged("Bo"))
            awaitLast().eventSink(AgentEditEvent.Back)
            assertThat(awaitLast().save).isEqualTo(AsyncAction.ConfirmingCancellation)
            awaitLast().eventSink(AgentEditEvent.Back)
            assertThat(awaitLast().save).isEqualTo(AsyncAction.Success(Unit))
            assertThat(edits).isEmpty()
        }
    }

    @Test
    fun `bounds that couldn't be read leave the name closed, and Retry reads them again`() = runTest {
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage())
        store.givenRead(AgentsResource.EditSchema(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Transport))
        createAgentEditPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.nameBounds).isInstanceOf(AsyncData.Failure::class.java)
            state.eventSink(AgentEditEvent.RetryBounds)
            awaitLast()
            assertThat(store.reread).containsExactly(AgentsResource.EditSchema(AN_AGENT_ID))
        }
    }

    private fun givenRead(avatarUrl: String? = null) {
        store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(displayName = "Ann", avatarUrl = avatarUrl)))
        givenSchema()
    }

    private fun givenPickedFile(): File {
        val file = File.createTempFile("avatar", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        pickerProvider.givenResult(Uri.fromFile(file))
        mediaPreProcessor.givenResult(Result.success(MediaUploadInfo.AnyFile(file, FileInfo(MimeTypes.Jpeg, 3L, null, null))))
        return file
    }

    private var last: AgentEditState? = null

    private suspend fun AgentEditPresenter.testOnScreen(block: suspend TurbineTestContext<AgentEditState>.() -> Unit) {
        last = null
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED), block)
    }

    private suspend fun TurbineTestContext<AgentEditState>.awaitLast(): AgentEditState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }

    private fun createAgentEditPresenter() = AgentEditPresenter(
        agentId = AN_AGENT_ID,
        store = store,
        repository = repository,
        matrixClient = client,
        pickerProvider = pickerProvider,
        mediaPreProcessor = mediaPreProcessor,
        temporaryUriDeleter = FakeTemporaryUriDeleter(deleteLambda = {}),
        outgoingFiles = OutgoingFiles(temporaryFolder.root),
        mediaOptimizationConfigProvider = FakeMediaOptimizationConfigProvider(),
        permissionsPresenterFactory = FakePermissionsPresenterFactory(),
    )
}
