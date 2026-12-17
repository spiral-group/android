/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcatalog.impl.backgammon
import io.element.android.features.spiralcatalog.impl.catalogue.FakeSpiralCatalogStore
import io.element.android.features.spiralcatalog.impl.catalogue.SpiralCatalogMemory
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogLoad
import io.element.android.features.spiralcatalog.impl.dice
import io.element.android.features.spiralcatalog.impl.fishing
import io.element.android.features.spiralcatalog.impl.rsvp
import io.element.android.features.spiralcatalog.impl.seaBattle
import io.element.android.features.spiralcatalog.impl.shelvesForTwo
import io.element.android.features.spiralcatalog.impl.shelvesInTheCataloguesOrder
import io.element.android.features.spiralcatalog.impl.whoWheel
import io.element.android.features.spiralpost.api.SpiralAppPublishException
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralSeed
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogResolution
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogSection
import io.element.android.libraries.matrix.api.spiral.posts.SpiralMountVerdict
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalog
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * I7 rows 12, 13, 14, 18, 19 and 20: a template's page. The shelves, the facts and asks, the packing, the 2 MiB bound and the shape are the
 * posts crate's answers, canned from its vectors (CatalogVectorAnswers.kt, CatalogPostFixtures.kt); the page maps them and decides none.
 * The agent's paths are iOS's `choiceAction(for:)`.
 */
class SpiralCatalogPostPresenterTest {
    private val roomId = RoomId("!friends:server.org")
    private val ann = anAgentCard(userId = UserId("@assistant-ann:server.org"))
    private val agentsStore = FakeAgentsStore().apply {
        givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))
    }
    private val handOffs = RecordingHandOffs()
    private val sends = SpiralCatalogSends()
    private val snackbar = SnackbarDispatcher()
    private val publisher = FakeSpiralAppPublisher()
    private val refusalSends = FakeSpiralRefusalSends()
    private val sheet = FakeSpiralSendRefusalSheet()
    private var noPage = 0
    private val opened = mutableListOf<Pair<String, String>>()

    // Row 12: the pager over the shelf the template lives in, and its pill

    @Test
    fun `a tapped cell opens on its page, in the pager of the shelf it lives in`() = runTest {
        presenter(itemId = seaBattle.id, people = 2).test {
            val state = awaitState { it.pages.isNotEmpty() }
            assertThat(state.pages.map { it.item }).containsExactlyElementsIn(shelvesForTwo.first { it.id == "two" }.items).inOrder()
            assertThat(state.current?.item).isEqualTo(seaBattle)
            assertThat(state.pill).isEqualTo(CatalogPill(section = "For two", number = 3, count = 4))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a card from the New slider opens in the shelf it lives in`() = runTest {
        presenter(itemId = fishing.id, people = null).test {
            val state = awaitState { it.pages.isNotEmpty() }
            assertThat(state.pages.map { it.item }).containsExactly(fishing)
            assertThat(state.pill).isEqualTo(CatalogPill(section = "High scores", number = 1, count = 1))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a swipe moves the pill and stays in the shelf`() = runTest {
        presenter(itemId = seaBattle.id, people = 2).test {
            val state = awaitState { it.pages.isNotEmpty() }
            state.eventSink(SpiralCatalogPostEvent.ShowPage(3))

            val swiped = awaitState { it.page == 3 }
            assertThat(swiped.current?.item).isEqualTo(backgammon)
            assertThat(swiped.pages.map { it.item }).isEqualTo(state.pages.map { it.item })
            assertThat(swiped.pill).isEqualTo(CatalogPill(section = "For two", number = 4, count = 4))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the page sizes its post by the posts crate's display aspect`() = runTest {
        // Vector «aspect»: «1:9 is clamped to the narrowest», 0.5
        val artifacts = artifacts(displayAspect = { aspect -> if (aspect == "1:9") 0.5 else error("no vector answers $aspect") })
        val tall = seaBattle.copy(aspect = "1:9")
        val catalog = catalogOf(listOf(SpiralCatalogSection("two", "For two", listOf(tall))))

        presenter(itemId = tall.id, catalog = catalog, artifacts = artifacts).test {
            assertThat(awaitState { it.current != null }.current?.aspect).isEqualTo(0.5)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Row 13: one post runs, the page in front's

    @Test
    fun `only the page in front has a post to run, and a swipe hands it on`() = runTest {
        presenter(itemId = seaBattle.id, people = 2).test {
            val first = awaitState { it.current?.live != null }
            assertThat(first.pages.mapNotNull { it.live }).containsExactly(first.current?.live)
            assertThat(first.current?.live?.sha256).isEqualTo(digestOf(seaBattle))

            first.eventSink(SpiralCatalogPostEvent.ShowPage(3))

            val swiped = awaitState { it.page == 3 && it.current?.live != null }
            assertThat(swiped.current?.live?.sha256).isEqualTo(digestOf(backgammon))
            assertWithMessage("the page left runs nothing").that(swiped.pages.mapNotNull { it.live }).containsExactly(swiped.current?.live)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Row 14: the live post is I6b's preview, so its retries are the registry's (SpiralPostPreviewRegistryTest)

    @Test
    fun `the live post is the packed template opened as the posts crate opens it, played as a preview among this room's people`() = runTest {
        val artifact = artifactOf(DICE_SHA256, "tpl-dice")
        val artifacts = artifacts(
            pack = { manifest, module, title ->
                if (manifest == DICE_MANIFEST && module == DICE_MODULE && title == dice.title) {
                    Result.success(SpiralPackedPost("packed dice".encodeToByteArray(), dicePost(title)))
                } else {
                    error("no vector answers this pack")
                }
            },
            open = { packed, claim -> if (claim == DICE_SHA256) SpiralArtifactOpening.Opened(artifact) else error("opened under $claim, $packed") },
        )
        val files = FakeSpiralCatalogTemplateFiles(filesResult = { if (it == dice) SpiralCatalogTemplate(DICE_MANIFEST, DICE_MODULE) else null })

        presenter(itemId = dice.id, files = files, artifacts = artifacts).test {
            val live = awaitState { it.current?.live != null }.current!!.live!!
            assertWithMessage("opened under the digest its post names").that(opened.map { it.second }).contains(DICE_SHA256)
            val code = live.code as SpiralPostCode.Preview
            assertThat(code.artifact).isSameInstanceAs(artifact)
            assertThat(code.landing.roomId().getOrNull()).isEqualTo(roomId)
            assertThat(live.sha256).isEqualTo(DICE_SHA256)
            assertThat(live.title).isEqualTo(dice.title)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a template the posts crate won't open has no post to run, and the page keeps its still`() = runTest {
        val artifacts = artifacts(open = { _, _ -> SpiralArtifactOpening.Refused("digest_mismatch") })

        presenter(itemId = dice.id, artifacts = artifacts).test {
            // A refusal of the crate's like any other: Send off without a line, and nothing to run
            val state = awaitState { it.current?.send == CatalogSend.Refused }
            assertThat(state.current?.item).isEqualTo(dice)
            assertThat(state.current?.live).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Row 18: Send through I5

    @Test
    fun `Send publishes the template through I5 into this room, then hands back the room's name`() = runTest {
        val files = FakeSpiralCatalogTemplateFiles(filesResult = { if (it == dice) SpiralCatalogTemplate(DICE_MANIFEST, DICE_MODULE) else null })
        val artifacts = artifacts(pack = { _, _, title -> Result.success(SpiralPackedPost("packed dice".encodeToByteArray(), dicePost(title))) })

        presenter(itemId = dice.id, files = files, artifacts = artifacts).test {
            awaitState { it.current?.send == CatalogSend.Ready }.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()

            assertThat(publisher.templates).containsExactly(TemplatePublish(DICE_MANIFEST, DICE_MODULE, dice.title, roomId))
            assertThat(handOffs.published).containsExactly("Friends")
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Found on the emulator: a page's Send, composed while another page was in front, sent that page's template
    @Test
    fun `Send sends the page in front, whichever state's sink the button holds`() = runTest {
        presenter(itemId = seaBattle.id, people = 2).test {
            val first = awaitState { it.current?.send == CatalogSend.Ready }
            first.eventSink(SpiralCatalogPostEvent.ShowPage(3))
            awaitState { it.page == 3 && it.current?.send == CatalogSend.Ready }

            first.eventSink(SpiralCatalogPostEvent.Send(backgammon.id))
            consumeItemsUntilTimeout()

            assertThat(publisher.templates.map { it.title }).containsExactly(backgammon.title)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a Send from a page that isn't the settled one in front sends nothing`() = runTest {
        presenter(itemId = seaBattle.id, people = 2).test {
            val first = awaitState { it.current?.send == CatalogSend.Ready }
            first.eventSink(SpiralCatalogPostEvent.ShowPage(3))
            awaitState { it.page == 3 && it.current?.send == CatalogSend.Ready }

            first.eventSink(SpiralCatalogPostEvent.Send(seaBattle.id))
            consumeItemsUntilTimeout()

            assertThat(publisher.templates).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Send goes through the room's resolve sheet, and Publishing gives way while the sheet asks`() = runTest {
        refusalSends.refusal = SpiralRawSendException.IdentityViolations(listOf(UserId("@bob:server.org")))

        presenter(itemId = dice.id).test {
            val ready = awaitState { it.current?.send == CatalogSend.Ready }
            ready.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            val asking = consumeItemsUntilTimeout().lastOrNull() ?: ready

            assertWithMessage("the send asked the room's sheet").that(sheet.asked).hasSize(1)
            assertWithMessage("no «Publishing…» over the sheet").that(asking.isSending).isFalse()

            sheet.answer(SpiralRefusalAnswer.SendAnyway)
            consumeItemsUntilTimeout()
            assertThat(publisher.sends.single()).isNotNull()
            assertThat(refusalSends.sent).isEqualTo(1)
            assertThat(handOffs.published).containsExactly("Friends")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Not now on the resolve sheet sends nothing and says nothing, and the catalogue stays`() = runTest {
        refusalSends.refusal = SpiralRawSendException.InsecureDevices(emptyMap())
        sheet.answer(SpiralRefusalAnswer.NotNow)

        presenter(itemId = dice.id).test {
            awaitState { it.current?.send == CatalogSend.Ready }.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            val after = consumeItemsUntilTimeout()

            assertThat(sheet.asked).hasSize(1)
            assertThat(refusalSends.sent).isEqualTo(0)
            assertThat(toast()).isNull()
            assertThat(handOffs.published).isEmpty()
            assertThat(after.lastOrNull()?.isSending ?: false).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a second Send while the first runs publishes nothing more`() = runTest {
        refusalSends.refusal = SpiralRawSendException.InsecureDevices(emptyMap())

        presenter(itemId = dice.id).test {
            val ready = awaitState { it.current?.send == CatalogSend.Ready }
            ready.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            ready.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()
            ready.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()

            sheet.answer(SpiralRefusalAnswer.SendAnyway)
            consumeItemsUntilTimeout()
            assertThat(publisher.templates).hasSize(1)
            assertThat(refusalSends.sent).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // I7b: a font-size or language change makes the page again while its Send runs on in the room's scope
    @Test
    fun `a page made again while its Send runs keeps Send off, and closes the catalogue when the post is in`() = runTest {
        val sent = CompletableDeferred<Unit>()
        val publisher = FakeSpiralAppPublisher {
            sent.await()
            Result.success(EventId("\$post"))
        }
        presenter(itemId = dice.id, publisher = publisher).test {
            awaitState { it.current?.send == CatalogSend.Ready }.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            awaitState { it.isSending }
            cancelAndIgnoreRemainingEvents()
        }
        val again = RecordingHandOffs()
        presenter(itemId = dice.id, publisher = publisher, handOffs = again).test {
            val restored = awaitState { it.isSending && it.current?.send == CatalogSend.Ready }
            restored.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()
            assertWithMessage("no second post").that(publisher.templates).hasSize(1)

            sent.complete(Unit)
            awaitState { !it.isSending }
            assertThat(again.published).containsExactly("Friends")
            assertWithMessage("the first page is gone").that(handOffs.published).isEmpty()
            assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_draft_published_into, listOf("Friends")))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Back to the catalogue while Send runs still closes it when the post is in`() = runTest {
        val sent = CompletableDeferred<Unit>()
        val publisher = FakeSpiralAppPublisher {
            sent.await()
            Result.success(EventId("\$post"))
        }
        presenter(itemId = dice.id, publisher = publisher).test {
            awaitState { it.current?.send == CatalogSend.Ready }.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            awaitState { it.isSending }
            cancelAndIgnoreRemainingEvents()
        }
        // The page is gone; its Send runs on in the room's scope, which the test's background scope stands for
        sent.complete(Unit)
        runCurrent()
        assertThat(handOffs.published).containsExactly("Friends")
    }

    @Test
    fun `a Send that fails lets the room send again`() = runTest {
        val publisher = FakeSpiralAppPublisher { Result.failure(SpiralAppPublishException.TooLarge(ONE_BYTE_PAST_2_MIB.toInt())) }
        presenter(itemId = dice.id, publisher = publisher).test {
            val ready = awaitState { it.current?.send == CatalogSend.Ready }
            ready.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()
            ready.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()
            assertThat(publisher.templates).hasSize(2)
            assertThat(handOffs.published).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a publish refused for its size says so, and the catalogue stays`() = runTest {
        val publisher = FakeSpiralAppPublisher { Result.failure(SpiralAppPublishException.TooLarge(ONE_BYTE_PAST_2_MIB.toInt())) }

        presenter(itemId = dice.id, publisher = publisher).test {
            awaitState { it.current?.send == CatalogSend.Ready }.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()

            assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_too_large))
            assertThat(handOffs.published).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `any other failed publish says the generic error, and the catalogue stays`() = runTest {
        val publisher = FakeSpiralAppPublisher { Result.failure(SpiralAppPublishException.Upload(RuntimeException("offline"))) }

        presenter(itemId = dice.id, publisher = publisher).test {
            awaitState { it.current?.send == CatalogSend.Ready }.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()

            assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(CommonStrings.error_unknown))
            assertThat(handOffs.published).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Row 19: the posts crate's size refusal

    @Test
    fun `a template over 2 MiB keeps Send off, with the line that says why`() = runTest {
        val artifacts = artifacts(pack = { _, _, _ -> Result.failure(SpiralPackRefusedException(SpiralPackRefusal.TooLarge(ONE_BYTE_PAST_2_MIB))) })

        presenter(itemId = dice.id, artifacts = artifacts).test {
            val state = awaitState { it.current?.send == CatalogSend.TooLarge }
            assertThat(state.current?.live).isNull()
            state.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()
            assertWithMessage("nothing is published past the bound").that(publisher.templates).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `any other refusal keeps Send off without a line`() = runTest {
        val artifacts = artifacts(pack = { _, _, _ -> Result.failure(SpiralPackRefusedException(SpiralPackRefusal.ManifestUnreadable)) })

        presenter(itemId = dice.id, artifacts = artifacts).test {
            val state = awaitState { it.current?.send == CatalogSend.Refused }
            assertThat(state.current?.live).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Send waits without a line until the template is packed`() = runTest {
        val files = CompletableDeferred<SpiralCatalogTemplate?>()

        presenter(itemId = dice.id, files = FakeSpiralCatalogTemplateFiles(filesResult = { files.await() })).test {
            val waiting = awaitState { it.current != null }
            assertThat(waiting.current?.send).isEqualTo(CatalogSend.Waiting)

            files.complete(SpiralCatalogTemplate(manifestOf(dice), moduleOf(dice)))
            assertThat(awaitState { it.current?.send != CatalogSend.Waiting }.current?.send).isEqualTo(CatalogSend.Ready)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `files that didn't arrive say so with Retry, and Retry fetches them again`() = runTest {
        var fetches = 0
        val files = FakeSpiralCatalogTemplateFiles(filesResult = { if (++fetches == 1) null else SpiralCatalogTemplate(manifestOf(it), moduleOf(it)) })

        presenter(itemId = dice.id, files = files).test {
            awaitState { it.current?.send == CatalogSend.Missing }.eventSink(SpiralCatalogPostEvent.RetryFiles)

            awaitState { it.current?.send == CatalogSend.Ready }
            assertThat(fetches).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `files that didn't arrive are fetched again when their page is back in front`() = runTest {
        val fetched = mutableListOf<String>()
        val files = FakeSpiralCatalogTemplateFiles(
            filesResult = {
                fetched += it.id
                if (fetched.count { id -> id == seaBattle.id } == 1 && it == seaBattle) null else SpiralCatalogTemplate(manifestOf(it), moduleOf(it))
            },
        )

        presenter(itemId = seaBattle.id, people = 2, files = files).test {
            val missing = awaitState { it.current?.send == CatalogSend.Missing }
            missing.eventSink(SpiralCatalogPostEvent.ShowPage(3))
            awaitState { it.page == 3 && it.current?.send == CatalogSend.Ready }
            missing.eventSink(SpiralCatalogPostEvent.ShowPage(2))

            awaitState { it.page == 2 && it.current?.send == CatalogSend.Ready }
            assertThat(fetched.count { it == seaBattle.id }).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `while a thread with the agent starts, the page says so and takes no second start`() = runTest {
        val source = CompletableDeferred<String?>()
        val files = FakeSpiralCatalogTemplateFiles(sourceResult = { source.await() })

        presenter(itemId = dice.id, files = files).test {
            val state = awaitState { it.current?.choice == CatalogChoice.Publish(canChange = true) }
            state.eventSink(SpiralCatalogPostEvent.Change)
            awaitState { it.isStarting }
            state.eventSink(SpiralCatalogPostEvent.Change)
            state.eventSink(SpiralCatalogPostEvent.FillIn)

            source.complete(sourceOf(dice))
            awaitState { !it.isStarting }
            consumeItemsUntilTimeout()
            assertThat(handOffs.threads).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a module that can't be used keeps Send off with no line and no Retry`() = runTest {
        val files = FakeSpiralCatalogTemplateFiles(fetchResult = { SpiralCatalogTemplateFetch.Unusable })

        presenter(itemId = dice.id, files = files).test {
            assertThat(awaitState { it.current?.send != CatalogSend.Waiting }.current?.send).isEqualTo(CatalogSend.Refused)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a file past a post's bound keeps Send off with the too-large line, not a connection's`() = runTest {
        val files = FakeSpiralCatalogTemplateFiles(fetchResult = { SpiralCatalogTemplateFetch.TooLarge })

        presenter(itemId = dice.id, files = files).test {
            assertThat(awaitState { it.current?.send != CatalogSend.Waiting }.current?.send).isEqualTo(CatalogSend.TooLarge)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // § 2.2 step 4: only a template on a shelf has a page; a link to any other opens the catalogue
    @Test
    fun `a link to a template on no shelf opens the catalogue rather than an empty page`() = runTest {
        presenter(itemId = "not-in-the-catalogue").test {
            consumeItemsUntilTimeout()
            assertThat(noPage).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // A link's page whose catalogue can't be read: the catalogue under it shows its own error and Retry, not a blank page
    @Test
    fun `a link's page hands back when the catalogue couldn't be read`() = runTest {
        presenter(itemId = dice.id, load = SpiralCatalogLoad.Failed).test {
            consumeItemsUntilTimeout()
            assertThat(noPage).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a link's page hands back when the catalogue needs a newer app`() = runTest {
        presenter(itemId = dice.id, load = SpiralCatalogLoad.NeedsUpdate).test {
            consumeItemsUntilTimeout()
            assertThat(noPage).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a template on a shelf keeps its page`() = runTest {
        presenter(itemId = dice.id).test {
            awaitState { it.pages.isNotEmpty() }
            consumeItemsUntilTimeout()
            assertThat(noPage).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Row 20: the agent's paths, one state each (iOS choiceAction)

    @Test
    fun `with an agent, a template to send offers Change, which starts the agent's thread with the template as its seed`() = runTest {
        presenter(itemId = dice.id).test {
            val state = awaitState { it.current?.choice == CatalogChoice.Publish(canChange = true) }
            state.eventSink(SpiralCatalogPostEvent.Change)
            consumeItemsUntilTimeout()

            val seed = SpiralSeed(title = dice.title, aspect = dice.aspect, source = sourceOf(dice), asks = null)
            assertThat(handOffs.threads).containsExactly(ann.userId to SpiralThreadOpeners(seed = seed))
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Decision 3 of lane I7b: several agents are asked only once a path with the agent was chosen, as iOS's `chooseAgent`
    @Test
    fun `with several agents, Change asks which agent, and the one picked starts the thread`() = runTest {
        val bob = anAgentCard(userId = UserId("@assistant-bob:server.org"), displayName = "Bob")
        agentsStore.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann, bob)))))

        presenter(itemId = dice.id).test {
            awaitState { it.current?.choice == CatalogChoice.Publish(canChange = true) }.eventSink(SpiralCatalogPostEvent.Change)
            val picking = awaitState { it.agentPicker != null }
            assertThat(picking.agentPicker).containsExactly(ann, bob).inOrder()
            assertThat(handOffs.threads).isEmpty()

            picking.eventSink(SpiralCatalogPostEvent.PickAgent(bob.userId))
            consumeItemsUntilTimeout()

            val seed = SpiralSeed(title = dice.title, aspect = dice.aspect, source = sourceOf(dice), asks = null)
            assertThat(handOffs.threads).containsExactly(bob.userId to SpiralThreadOpeners(seed = seed))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `with several agents, closing the picker starts nothing`() = runTest {
        val bob = anAgentCard(userId = UserId("@assistant-bob:server.org"), displayName = "Bob")
        agentsStore.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann, bob)))))

        presenter(itemId = rsvp.id).test {
            awaitState { it.current?.choice == CatalogChoice.FillIn(ask = rsvp.ask!!) }.eventSink(SpiralCatalogPostEvent.FillIn)
            awaitState { it.agentPicker != null }.eventSink(SpiralCatalogPostEvent.DismissPicker)
            assertThat(awaitState { it.agentPicker == null }.agentPicker).isNull()
            consumeItemsUntilTimeout()

            assertThat(handOffs.threads).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a template with asks offers Fill in, whose thread starts with the seed and the asks`() = runTest {
        presenter(itemId = rsvp.id).test {
            val state = awaitState { it.current?.choice == CatalogChoice.FillIn(ask = rsvp.ask!!) }
            state.eventSink(SpiralCatalogPostEvent.FillIn)
            consumeItemsUntilTimeout()

            val seed = SpiralSeed(title = rsvp.title, aspect = rsvp.aspect, source = sourceOf(rsvp), asks = rsvp.ask)
            assertThat(handOffs.threads).containsExactly(ann.userId to SpiralThreadOpeners(seed = seed))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `with no agent, a template with asks offers Create an agent, which goes to the Agents tab`() = runTest {
        agentsStore.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = emptyList()))))

        presenter(itemId = rsvp.id).test {
            awaitState { it.current?.choice == CatalogChoice.CreateAgent }.eventSink(SpiralCatalogPostEvent.CreateAgent)
            consumeItemsUntilTimeout()

            assertThat(handOffs.agentsShown).isEqualTo(1)
            assertThat(handOffs.threads).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an agent being set up shows the waiting button`() = runTest {
        agentsStore.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = emptyList())), isProvisioning = true))

        presenter(itemId = rsvp.id).test {
            assertThat(awaitState { it.current != null && it.current?.choice !is CatalogChoice.AgentUnknown }.current?.choice)
                .isEqualTo(CatalogChoice.AgentSettingUp)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `agents that couldn't be read show Retry, which reads them again in place and spins meanwhile`() = runTest {
        agentsStore.givenRead(AgentsResource.Spaces, AgentsRead.Failed(AgentsError.Transport))

        presenter(itemId = rsvp.id).test {
            val failed = awaitState { it.current?.choice == CatalogChoice.AgentUnknown(isReading = false) }
            assertWithMessage("a failed read is never «no agent»").that(failed.current?.choice).isNotEqualTo(CatalogChoice.CreateAgent)

            failed.eventSink(SpiralCatalogPostEvent.RetryAgents)
            agentsStore.givenRead(AgentsResource.Spaces, AgentsRead.Loading)
            awaitState { it.current?.choice == CatalogChoice.AgentUnknown(isReading = true) }

            agentsStore.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))
            awaitState { it.current?.choice == CatalogChoice.FillIn(ask = rsvp.ask!!) }
            consumeItemsUntilTimeout()
            assertWithMessage("read again where it is").that(agentsStore.reread + agentsStore.refreshed).contains(AgentsResource.Spaces)
            assertThat(handOffs.agentsShown).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `without an agent, a template to send offers Send alone, never blocked by the agents' read`() = runTest {
        agentsStore.givenRead(AgentsResource.Spaces, AgentsRead.Failed(AgentsError.Transport))

        presenter(itemId = dice.id).test {
            val state = awaitState { it.current?.send == CatalogSend.Ready }
            assertThat(state.current?.choice).isEqualTo(CatalogChoice.Publish(canChange = false))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a source that can't be fetched starts no thread, and says so`() = runTest {
        presenter(itemId = dice.id, files = FakeSpiralCatalogTemplateFiles(sourceResult = { null })).test {
            awaitState { it.current?.choice == CatalogChoice.Publish(canChange = true) }.eventSink(SpiralCatalogPostEvent.Change)
            consumeItemsUntilTimeout()

            assertThat(handOffs.threads).isEmpty()
            assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(CommonStrings.error_unknown))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a page made again while the room's sheet asks for its Send leaves the sheet in front, and the answer still sends`() = runTest {
        refusalSends.refusal = SpiralRawSendException.InsecureDevices(emptyMap())
        presenter(itemId = dice.id).test {
            awaitState { it.current?.send == CatalogSend.Ready }.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()
            assertThat(sheet.asked).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
        val again = RecordingHandOffs()
        presenter(itemId = dice.id, handOffs = again).test {
            val states = consumeItemsUntilTimeout()
            assertWithMessage("no «Publishing…» over the sheet, from the first frame").that(states.none { it.isSending }).isTrue()
            val restored = states.last()
            restored.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            consumeItemsUntilTimeout()
            assertWithMessage("no second question, no second post").that(sheet.asked).hasSize(1)

            sheet.answer(SpiralRefusalAnswer.SendAnyway)
            consumeItemsUntilTimeout()
            assertThat(refusalSends.sent).isEqualTo(1)
            assertThat(again.published).containsExactly("Friends")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a Send whose room closed before it began frees the room`() = runTest {
        val roomScope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val room = FakeBaseRoom(roomId = roomId, roomCoroutineScope = roomScope)
        presenter(itemId = dice.id, room = room).test {
            val ready = awaitState { it.current?.send == CatalogSend.Ready }
            ready.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            // The room closes before its scope ran the Send
            roomScope.cancel()
            runCurrent()
            assertThat(publisher.templates).isEmpty()
            awaitState { !it.isSending }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(sends.isRunningNow(SpiralCatalogSends.Key(room.sessionId, roomId))).isFalse()
    }

    @Test
    fun `a Send running in one room leaves another room's Send live`() = runTest {
        val sent = CompletableDeferred<Unit>()
        val publisher = FakeSpiralAppPublisher {
            sent.await()
            Result.success(EventId("\$post"))
        }
        presenter(itemId = dice.id, publisher = publisher).test {
            awaitState { it.current?.send == CatalogSend.Ready }.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            awaitState { it.isSending }
            cancelAndIgnoreRemainingEvents()
        }
        val other = FakeBaseRoom(roomId = RoomId("!other:server.org"), roomCoroutineScope = backgroundScope)
        presenter(itemId = dice.id, publisher = publisher, room = other).test {
            val ready = awaitState { it.current?.send == CatalogSend.Ready }
            assertThat(ready.isSending).isFalse()
            ready.eventSink(SpiralCatalogPostEvent.Send(dice.id))
            awaitState { it.isSending }
            runCurrent()
            assertThat(publisher.templates.map { it.roomId }).containsExactly(roomId, RoomId("!other:server.org"))
            sent.complete(Unit)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun TestScope.presenter(
        itemId: String,
        people: Int? = 2,
        catalog: FakeSpiralCatalog = catalogOf(if (people == 2) shelvesForTwo else shelvesInTheCataloguesOrder),
        files: SpiralCatalogTemplateFiles = FakeSpiralCatalogTemplateFiles(),
        artifacts: FakeSpiralPostArtifacts = artifacts(),
        publisher: FakeSpiralAppPublisher = this@SpiralCatalogPostPresenterTest.publisher,
        load: SpiralCatalogLoad = SpiralCatalogLoad.Loaded(catalog),
        handOffs: RecordingHandOffs = this@SpiralCatalogPostPresenterTest.handOffs,
        room: FakeBaseRoom = FakeBaseRoom(roomId = roomId, roomCoroutineScope = backgroundScope),
    ) = SpiralCatalogPostPresenter(
        itemId = itemId,
        people = people,
        room = room,
        roomName = "Friends",
        store = FakeSpiralCatalogStore(catalog),
        // The catalogue under the page has read it: the page reads it from there
        memory = SpiralCatalogMemory().apply {
            this.load = load
            loadedAttempt = attempt
        },
        files = files,
        artifacts = artifacts,
        publisher = publisher,
        agentsStore = agentsStore,
        handOffs = handOffs,
        sends = sends,
        snackbarDispatcher = snackbar,
        refusalSends = refusalSends,
        sheet = sheet,
        onNoPage = { noPage++ },
    )

    /** P4's answers for today's catalogue in English, as [sections] shelves it: the fake knows nothing else. */
    private fun catalogOf(sections: List<SpiralCatalogSection>): FakeSpiralCatalog {
        val items = sections.flatMap { it.items }.distinct()
        return FakeSpiralCatalog(
            itemsResult = { items },
            sectionsResult = { sections },
            resolveResult = { id -> items.firstOrNull { it.id == id }?.let(SpiralCatalogResolution::Template) ?: SpiralCatalogResolution.Unknown },
        )
    }

    /**
     * The posts crate, answering for every template the stand-in packing and opening of CatalogPostFixtures (its plumbing followed through,
     * no rule of its own), unless a test gives a vector's answer.
     */
    private fun artifacts(
        pack: (String, String, String) -> Result<SpiralPackedPost> = { manifest, _, _ ->
            val item = allItems.first { manifest == manifestOf(it) }
            Result.success(packedOf(item))
        },
        open: (ByteArray, String) -> SpiralArtifactOpening = { _, claim -> SpiralArtifactOpening.Opened(artifactOf(claim, "tpl")) },
        displayAspect: (String) -> Double = { 1.0 },
    ) = FakeSpiralPostArtifacts(
        packTemplateResult = pack,
        openResult = { packed, claim ->
            opened += packed.decodeToString() to claim
            open(packed, claim)
        },
        displayAspectResult = displayAspect,
        digestResult = { packed -> allItems.firstOrNull { packedOf(it).packed.contentEquals(packed) }?.let(::digestOf) ?: DICE_SHA256 },
        mountVerdictResult = { runtime, _ -> SpiralMountVerdict.Mount(granted = emptyMap(), runtime = runtime) },
        isRuntimeSupportedResult = { true },
    )

    private val allItems: List<SpiralCatalogItem> = shelvesInTheCataloguesOrder.flatMap { it.items } + whoWheel

    private suspend fun toast() = snackbar.snackbarMessage.first()?.spiralText

    private suspend fun TurbineTestContext<SpiralCatalogPostState>.awaitState(predicate: (SpiralCatalogPostState) -> Boolean): SpiralCatalogPostState =
        consumeItemsUntilPredicate(predicate = predicate).last().also { assertWithMessage("no state matched").that(predicate(it)).isTrue() }
}
