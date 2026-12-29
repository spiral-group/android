/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.notice

import com.google.common.truth.Truth.assertThat
import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.test.FakeAiConsentService
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.hometabs.test.FakeHomeRoutes
import io.element.android.features.messages.impl.spiral.notice.SpiralNoticeState.ReaderAi
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.spiral.timeline.SpiralNotice
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** W3 § 10.1: the consent card's way to Settings and its «allowed» body; the relayed note's room; both kept for the room. */
class SpiralNoticePresenterTest {
    private val consentNeeded = SpiralNoticeContent(SpiralNotice.AiConsentNeeded("Nova"), plainBody = null)
    private val granted = AiConsent(granted = true, currentVersion = "2", decidedVersion = "2")
    private val refused = AiConsent(granted = false, currentVersion = "2", decidedVersion = "2")

    private fun relayed(roomId: String, from: String = "@olena:spiral.md") =
        SpiralNoticeContent(SpiralNotice.RelayedToOwner("Friday?", from, roomId), plainBody = null)

    private fun reads(consent: FakeAiConsentService = FakeAiConsentService(), client: FakeMatrixClient = FakeMatrixClient()) =
        SpiralNoticeReads(consent, client)

    private fun presenter(content: SpiralNoticeContent, reads: SpiralNoticeReads = reads(), routes: FakeHomeRoutes = FakeHomeRoutes()) =
        SpiralNoticePresenter(content, reads, routes)

    /** As the real service: a read that answers is what [FakeAiConsentService.value] holds after it. */
    private fun answering(consent: AiConsent, onRead: () -> Unit = {}): FakeAiConsentService {
        lateinit var service: FakeAiConsentService
        service = FakeAiConsentService(refreshResult = {
            onRead()
            service.value.value = consent
            AiConsentRead.Known(consent)
        })
        return service
    }

    @Test
    fun `a reader who hasn't allowed AI is offered the way, and it opens Privacy`() = runTest {
        val routes = FakeHomeRoutes()
        presenter(consentNeeded, reads(answering(refused)), routes).test {
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Unknown)
            val state = awaitItem()
            assertThat(state.readerAi).isEqualTo(ReaderAi.NotAllowed)
            state.eventSink(SpiralNoticeEvent.OpenAiSettings)
            assertThat(routes.opened).containsExactly(HomeRoute.Settings(SettingsTarget.Privacy))
        }
    }

    @Test
    fun `a reader who allowed AI is told so`() = runTest {
        presenter(consentNeeded, reads(answering(granted))).test {
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Unknown)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
        }
    }

    @Test
    fun `a failed read or no platform offers the way, whatever the service held before`() = runTest {
        for (read in listOf(AiConsentRead.Failed, AiConsentRead.NoPlatform)) {
            presenter(consentNeeded, reads(FakeAiConsentService(initialValue = granted, refreshResult = { read }))).test {
                assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Unknown)
                assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.NotAllowed)
                expectNoEvents()
            }
        }
    }

    @Test
    fun `allowing AI in Settings turns the card into «You allowed AI»`() = runTest {
        val consent = answering(refused)
        presenter(consentNeeded, reads(consent)).test {
            skipItems(1)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.NotAllowed)
            consent.value.value = granted
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
        }
    }

    @Test
    fun `a card scrolled in again starts from the room's answer and reads nothing more`() = runTest {
        var refreshes = 0
        val reads = reads(answering(granted) { refreshes++ })
        presenter(consentNeeded, reads).test {
            skipItems(1)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
        }
        presenter(consentNeeded, reads).test {
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
            expectNoEvents()
        }
        assertThat(refreshes).isEqualTo(1)
    }

    private fun consentNeededAt(sentAt: Long) = consentNeeded.copy(sentAt = sentAt)

    @Test
    fun `a newer notice reads the consent once more, so a consent taken back on another phone shows`() = runTest {
        var current = granted
        var refreshes = 0
        lateinit var service: FakeAiConsentService
        service = FakeAiConsentService(refreshResult = {
            refreshes++
            service.value.value = current
            AiConsentRead.Known(current)
        })
        val reads = reads(service)
        presenter(consentNeededAt(1_000), reads).test {
            skipItems(1)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
        }
        // Taken back on another phone: the agent's new notice is the only word of it
        current = refused
        presenter(consentNeededAt(2_000), reads).test {
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.NotAllowed)
        }
        // The older card scrolled in again reads nothing
        presenter(consentNeededAt(1_000), reads).test {
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.NotAllowed)
            expectNoEvents()
        }
        assertThat(refreshes).isEqualTo(2)
    }

    @Test
    fun `a newer notice's read that fails keeps the answer the room had`() = runTest {
        var failing = false
        lateinit var service: FakeAiConsentService
        service = FakeAiConsentService(refreshResult = {
            if (failing) {
                AiConsentRead.Failed
            } else {
                service.value.value = granted
                AiConsentRead.Known(granted)
            }
        })
        val reads = reads(service)
        presenter(consentNeededAt(1_000), reads).test {
            skipItems(1)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
        }
        failing = true
        presenter(consentNeededAt(2_000), reads).test {
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
            expectNoEvents()
        }
    }

    @Test
    fun `a newer notice's read that failed is tried again when the room is in front again`() = runTest {
        var current = granted
        var failing = false
        lateinit var service: FakeAiConsentService
        service = FakeAiConsentService(refreshResult = {
            if (failing) {
                AiConsentRead.Failed
            } else {
                service.value.value = current
                AiConsentRead.Known(current)
            }
        })
        val reads = reads(service)
        presenter(consentNeededAt(1_000), reads).test {
            skipItems(1)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
        }
        // Taken back on another phone, and the read for the agent's new notice fails
        current = refused
        failing = true
        presenter(consentNeededAt(2_000), reads).test {
            val state = awaitItem()
            assertThat(state.readerAi).isEqualTo(ReaderAi.Allowed)
            failing = false
            state.eventSink(SpiralNoticeEvent.Resumed)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.NotAllowed)
        }
    }

    @Test
    fun `allowed in Settings while no card was on screen, the next card says so`() = runTest {
        val consent = answering(refused)
        val reads = reads(consent)
        presenter(consentNeeded, reads).test {
            skipItems(1)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.NotAllowed)
        }
        consent.value.value = granted
        presenter(consentNeeded, reads).test {
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
            expectNoEvents()
        }
    }

    @Test
    fun `a failed read isn't kept, the room in front again reads again and a confirmed grant shows`() = runTest {
        var reads = 0
        lateinit var service: FakeAiConsentService
        service = FakeAiConsentService(initialValue = granted, refreshResult = {
            reads++
            if (reads == 1) {
                AiConsentRead.Failed
            } else {
                // An equal answer: the service's state keeps the object it held
                service.value.value = granted.copy()
                AiConsentRead.Known(granted.copy())
            }
        })
        presenter(consentNeeded, reads(service)).test {
            skipItems(1)
            val state = awaitItem()
            assertThat(state.readerAi).isEqualTo(ReaderAi.NotAllowed)
            state.eventSink(SpiralNoticeEvent.Resumed)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
        }
        assertThat(reads).isEqualTo(2)
    }

    @Test
    fun `a failed read isn't kept, the next card reads again`() = runTest {
        var failing = true
        val service = answering(granted).let { inner ->
            FakeAiConsentService(initialValue = granted, refreshResult = { if (failing) AiConsentRead.Failed else inner.refresh() })
        }
        val reads = reads(service)
        presenter(consentNeeded, reads).test {
            skipItems(1)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.NotAllowed)
        }
        failing = false
        presenter(consentNeeded, reads).test {
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.NotAllowed)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
        }
    }

    @Test
    fun `no platform is kept for the room`() = runTest {
        var refreshes = 0
        val reads = reads(FakeAiConsentService(refreshResult = {
            refreshes++
            AiConsentRead.NoPlatform
        }))
        presenter(consentNeeded, reads).test {
            skipItems(1)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.NotAllowed)
        }
        presenter(consentNeeded, reads).test {
            val state = awaitItem()
            assertThat(state.readerAi).isEqualTo(ReaderAi.NotAllowed)
            state.eventSink(SpiralNoticeEvent.Resumed)
            expectNoEvents()
        }
        assertThat(refreshes).isEqualTo(1)
    }

    @Test
    fun `a grant landing right after the read answered is not taken for a refusal`() = runTest {
        lateinit var service: FakeAiConsentService
        service = FakeAiConsentService(refreshResult = {
            // The service stored the refusal, then the reader allowed AI before the read's caller went on
            service.value.value = granted
            AiConsentRead.Known(refused)
        })
        presenter(consentNeeded, reads(service)).test {
            skipItems(1)
            assertThat(awaitItem().readerAi).isEqualTo(ReaderAi.Allowed)
        }
    }

    @Test
    fun `while the first read is out, the placeholder takes the size of what the device knew`() = runTest {
        for ((known, isAllowed) in listOf(granted to true, refused to false, null to false)) {
            val never = CompletableDeferred<AiConsentRead>()
            presenter(consentNeeded, reads(FakeAiConsentService(initialValue = known, refreshResult = { never.await() }))).test {
                val state = awaitItem()
                assertThat(state.readerAi).isEqualTo(ReaderAi.Unknown)
                assertThat(state.isPlaceholderAllowed).isEqualTo(isAllowed)
                expectNoEvents()
            }
        }
    }

    @Test
    fun `a relayed note names its room`() = runTest {
        val client = FakeMatrixClient().apply {
            getRoomInfoLambda = { id -> Result.success(aRoomInfo(id = id, name = "  Team  ")) }
        }
        presenter(relayed("!team:spiral.md"), reads(client = client)).test {
            assertThat(awaitItem().relayedRoomName).isNull()
            assertThat(awaitItem().relayedRoomName).isEqualTo("Team")
        }
    }

    // The staging walk, 2026-12-24: who writes to the owner through the assistant is no member of the owner's chat with it
    @Test
    fun `a relayed note names the person by their profile, read once for the room`() = runTest {
        val client = FakeMatrixClient().apply {
            getRoomInfoLambda = { Result.failure(IllegalStateException("not known")) }
            givenGetProfileResult(UserId("@olena:spiral.md"), Result.success(MatrixUser(UserId("@olena:spiral.md"), displayName = "  Olena\n\nKoval ")))
        }
        val reads = reads(client = client)
        presenter(relayed("!dm:spiral.md"), reads).test {
            assertThat(awaitItem().relayedPersonName).isNull()
            assertThat(awaitItem().relayedPersonName).isEqualTo("Olena Koval")
        }
        // Kept: the next card starts with it though the server wouldn't answer any more
        client.givenGetProfileResult(UserId("@olena:spiral.md"), Result.failure(IllegalStateException("gone")))
        presenter(relayed("!dm:spiral.md"), reads).test {
            assertThat(awaitItem().relayedPersonName).isEqualTo("Olena Koval")
            expectNoEvents()
        }
    }

    @Test
    fun `a profile that can't be read is asked for again by the next card, and one without a name names nobody`() = runTest {
        val client = FakeMatrixClient().apply { getRoomInfoLambda = { Result.failure(IllegalStateException("not known")) } }
        val reads = reads(client = client)
        presenter(relayed("!dm:spiral.md"), reads).test {
            assertThat(awaitItem().relayedPersonName).isNull()
            expectNoEvents()
        }
        client.givenGetProfileResult(UserId("@olena:spiral.md"), Result.success(MatrixUser(UserId("@olena:spiral.md"), displayName = "Olena")))
        presenter(relayed("!dm:spiral.md"), reads).test {
            skipItems(1)
            assertThat(awaitItem().relayedPersonName).isEqualTo("Olena")
        }
        client.givenGetProfileResult(UserId("@olena:spiral.md"), Result.success(MatrixUser(UserId("@olena:spiral.md"), displayName = " ")))
        presenter(relayed("!dm:spiral.md"), reads(client = client)).test {
            assertThat(awaitItem().relayedPersonName).isNull()
            expectNoEvents()
        }
    }

    @Test
    fun `a profile that couldn't be read is read when the room is in front again`() = runTest {
        val client = FakeMatrixClient().apply { getRoomInfoLambda = { Result.failure(IllegalStateException("not known")) } }
        presenter(relayed("!dm:spiral.md"), reads(client = client)).test {
            val offline = awaitItem()
            assertThat(offline.relayedPersonName).isNull()
            expectNoEvents()
            client.givenGetProfileResult(UserId("@olena:spiral.md"), Result.success(MatrixUser(UserId("@olena:spiral.md"), displayName = "Olena")))
            offline.eventSink(SpiralNoticeEvent.Resumed)
            assertThat(consumeItemsUntilPredicate { it.relayedPersonName != null }.last().relayedPersonName).isEqualTo("Olena")
        }
    }

    @Test
    fun `the reader's own note and an id that isn't a person's name nobody`() = runTest {
        val client = FakeMatrixClient().apply {
            getRoomInfoLambda = { Result.failure(IllegalStateException("not known")) }
            givenGetProfileResult(sessionId, Result.success(MatrixUser(sessionId, displayName = "Me")))
        }
        for (from in listOf(client.sessionId.value, "@not an id")) {
            presenter(relayed("!dm:spiral.md", from = from), reads(client = client)).test {
                assertThat(awaitItem().relayedPersonName).isNull()
                expectNoEvents()
            }
        }
    }

    @Test
    fun `a relayed note scrolled in again starts with its room's name and reads nothing more`() = runTest {
        val asked = mutableListOf<RoomId>()
        val client = FakeMatrixClient().apply {
            getRoomInfoLambda = { id ->
                asked += id
                Result.success(aRoomInfo(id = id, name = "Team"))
            }
        }
        val reads = reads(client = client)
        presenter(relayed("!team:spiral.md"), reads).test {
            skipItems(1)
            assertThat(awaitItem().relayedRoomName).isEqualTo("Team")
        }
        presenter(relayed("!team:spiral.md"), reads).test {
            assertThat(awaitItem().relayedRoomName).isEqualTo("Team")
            expectNoEvents()
        }
        assertThat(asked).hasSize(1)
    }

    @Test
    fun `an unknown, nameless or unreadable room names nothing`() = runTest {
        val answers = listOf<Result<RoomInfo?>>(
            Result.success(null),
            Result.success(aRoomInfo(name = " ")),
            Result.success(aRoomInfo(name = null)),
            Result.failure(IllegalStateException("gone")),
        )
        for (answer in answers) {
            val client = FakeMatrixClient().apply { getRoomInfoLambda = { answer } }
            presenter(relayed("!team:spiral.md"), reads(client = client)).test {
                assertThat(awaitItem().relayedRoomName).isNull()
                expectNoEvents()
            }
        }
    }

    @Test
    fun `an id that isn't a room id never reaches the SDK`() = runTest {
        val asked = mutableListOf<RoomId>()
        val client = FakeMatrixClient().apply {
            getRoomInfoLambda = { id ->
                asked += id
                Result.success(aRoomInfo(id = id, name = "Team"))
            }
        }
        for (id in listOf("team", "!", "@olena:spiral.md", "")) {
            presenter(relayed(id), reads(client = client)).test {
                assertThat(awaitItem().relayedRoomName).isNull()
                expectNoEvents()
            }
        }
        assertThat(asked).isEmpty()
    }

    @Test
    fun `other notices read nothing`() = runTest {
        // The fakes' refresh fails the test when called
        presenter(SpiralNoticeContent(SpiralNotice.ReplyFailed, plainBody = null)).test {
            val state = awaitItem()
            assertThat(state.readerAi).isEqualTo(ReaderAi.Unknown)
            assertThat(state.relayedRoomName).isNull()
            expectNoEvents()
        }
    }
}
