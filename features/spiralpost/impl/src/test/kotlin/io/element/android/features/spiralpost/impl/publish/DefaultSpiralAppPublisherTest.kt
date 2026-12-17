/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.publish

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralAppPublishException
import io.element.android.features.spiralpost.api.SpiralPostRawSend
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.features.spiralpost.impl.drafts.SpiralSent
import io.element.android.features.spiralpost.impl.drafts.sendThroughRefusals
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.media.SpiralEncryptedUpload
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContentException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContentRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditRefusal
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPosts
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import timber.log.Timber

/**
 * W9 § 5, iOS `SpiralAppPublisher`: putting a post into a room. What is packed and what the content says are the SDK's
 * (`spiralPostPackTemplate`, `spiralPostContentJson`; the W9 `template` and `content` vectors run them on a device); here a fake SDK
 * answers, and what is tested is the publisher: it uploads what the SDK packed, once, sends what the SDK built, and maps each refusal.
 */
class DefaultSpiralAppPublisherTest {
    private val fileJson = """{"url":"mxc://spiral.md/x","key":{"kty":"oct","k":"k-secret","alg":"A256CTR","ext":true,"key_ops":["encrypt","decrypt"]},""" +
        """"iv":"i","hashes":{"sha256":"h"},"v":"v2"}"""
    private val upload = SpiralEncryptedUpload("mxc://spiral.md/x", fileJson)
    private val bytes = byteArrayOf(1, 2, 3)
    private val post = SpiralPostContent(
        body = "Табло",
        title = "Табло",
        appId = "tpl-scoreboard",
        runtime = "1.3",
        aspect = "3:4",
        stateChannel = "matrix",
        sha256 = digestOf(bytes),
    )
    private val manifest = """{"app_id":"tpl-dice","runtime":"1.2","entry":"app.js","capabilities":["time.read"],"aspect":"4:3"}"""
    private val module = "export default function Dice() { return null }"

    private val uploads = mutableListOf<ByteArray>()
    private val sends = mutableListOf<Pair<String, String>>()

    // The SDK's open, faked: what it opens is the bytes the claim names; the case of the claim is the SDK's to ignore, as it does
    private val claims = mutableListOf<String>()
    private val opensByDigest = { packed: ByteArray, claim: String ->
        claims += claim
        if (digestOf(packed) == claim.lowercase()) {
            SpiralArtifactOpening.Opened(SpiralAppArtifact(digestOf(packed), aSpiralAppManifest(), packed, isCompiled = true))
        } else {
            SpiralArtifactOpening.Refused("digest_mismatch")
        }
    }

    /** The SDK, faked: the content names the post's digest and carries the file it is given; a template packs to its texts' bytes. */
    private val sdk = FakeSpiralPostArtifacts(
        openResult = opensByDigest,
        postContentResult = { post, file -> Result.success("""{"sha256":"${post.sha256}","file":$file}""") },
        packTemplateResult = { manifest, module, title ->
            val packed = (manifest + module).toByteArray()
            Result.success(SpiralPackedPost(packed, post.copy(title = title, body = title, sha256 = digestOf(packed))))
        },
    )

    private fun TestScope.publisher(
        uploadResult: (ByteArray) -> Result<SpiralEncryptedUpload> = { Result.success(upload) },
        artifacts: FakeSpiralPostArtifacts = sdk,
        opens: (Long) -> Boolean = { true },
    ) = DefaultSpiralAppPublisher(
        FakeMatrixClient(
            spiral = FakeSpiralClient(
                uploadEncryptedMediaResult = {
                    uploads += it
                    uploadResult(it)
                },
            ),
        ),
        artifacts,
        testCoroutineDispatchers(),
        FakeSpiralAppPosts(artifactOpensResult = opens),
    )

    private fun TestScope.room(sendResult: (String, String) -> Result<EventId> = { _, _ -> Result.success(EventId("\$post")) }) = FakeBaseRoom(
        roomCoroutineScope = backgroundScope,
        spiral = FakeSpiralRoom(
            events = FakeSpiralRoomEvents(
                sendRawResult = { type, content, _ ->
                    sends += type to content
                    sendResult(type, content)
                },
            ),
        ),
    )

    @After
    fun tearDown() = Timber.uprootAll()

    private suspend fun cancelled(block: suspend () -> Unit): Boolean = try {
        block()
        false
    } catch (_: CancellationException) {
        true
    }

    @Test
    fun `the SDK's content goes out as an m_room_message, built from the upload's file`() = runTest {
        val built = mutableListOf<Pair<SpiralPostContent, String>>()
        val artifacts = FakeSpiralPostArtifacts(openResult = opensByDigest, postContentResult = { post, file ->
            built += post to file
            Result.success("built")
        })
        val result = publisher(artifacts = artifacts).publish(bytes, post, room())

        assertThat(result.getOrThrow()).isEqualTo(EventId("\$post"))
        assertThat(built.single()).isEqualTo(post to fileJson)
        assertThat(sends.single()).isEqualTo("m.room.message" to "built")
    }

    private val edits = mutableListOf<Triple<EventId, SpiralPostContent, String>>()

    /** The SDK's edit, faked: the content names the event it replaces; the sends go where [room]'s do. */
    private fun TestScope.editRoom(
        editResult: () -> Result<String> = { Result.success("edit") },
        checkResult: () -> Result<Unit> = { Result.success(Unit) },
        sendResult: (String, String) -> Result<EventId> = { _, _ -> Result.success(EventId("\$edit")) },
    ) = FakeBaseRoom(
        roomCoroutineScope = backgroundScope,
        spiral = FakeSpiralRoom(
            events = FakeSpiralRoomEvents(
                postEditContentResult = { eventId, post, file ->
                    edits += Triple(eventId, post, file)
                    editResult()
                },
                postEditCheckResult = { _, _ -> checkResult() },
                sendRawResult = { type, content, _ ->
                    sends += type to content
                    sendResult(type, content)
                },
            ),
        ),
    )

    @Test
    fun `an update uploads the new bytes once and sends the SDK's edit of that event raw, its id when the server has it`() = runTest {
        val result = publisher().update(bytes, post, editRoom(), EventId("\$live"))

        assertThat(result.getOrThrow()).isEqualTo(EventId("\$edit"))
        assertThat(uploads.single()).isEqualTo(bytes)
        assertThat(edits.single()).isEqualTo(Triple(EventId("\$live"), post, fileJson))
        assertThat(sends.single()).isEqualTo("m.room.message" to "edit")
    }

    @Test
    fun `an update the SDK's open refuses uploads nothing and edits nothing`() = runTest {
        val result = publisher().update(bytes, post.copy(sha256 = "0".repeat(64)), editRoom(), EventId("\$live"))

        assertThat(result.exceptionOrNull()).isInstanceOf(SpiralAppPublishException.Unopenable::class.java)
        assertThat(uploads).isEmpty()
        assertThat(edits).isEmpty()
    }

    @Test
    fun `an update past every reader's limit uploads nothing`() = runTest {
        val result = publisher(opens = { false }).update(bytes, post, editRoom(), EventId("\$live"))

        assertThat(result.exceptionOrNull()).isInstanceOf(SpiralAppPublishException.TooLarge::class.java)
        assertThat(uploads).isEmpty()
        assertThat(edits).isEmpty()
    }

    @Test
    fun `an edit the SDK refuses sends nothing, and the refusal is the update's`() = runTest {
        SpiralPostEditRefusal.entries.forEach { refusal ->
            sends.clear()
            val result = publisher().update(bytes, post, editRoom({ Result.failure(SpiralPostEditException(refusal)) }), EventId("\$live"))

            val error = result.exceptionOrNull()
            assertThat(error).isInstanceOf(SpiralAppPublishException.EditRefused::class.java)
            assertThat((error as SpiralAppPublishException.EditRefused).refusal).isEqualTo(refusal)
            assertThat(sends).isEmpty()
        }
    }

    @Test
    fun `an edit the SDK failed to build, not a refusal, is the SDK's failure and sends nothing`() = runTest {
        val result = publisher().update(bytes, post, editRoom({ Result.failure(IllegalStateException("ffi")) }), EventId("\$live"))

        assertThat(result.exceptionOrNull()).isInstanceOf(SpiralAppPublishException.SdkFailed::class.java)
        assertThat(sends).isEmpty()
    }

    @Test
    fun `a refused edit send is the update's send failure, with the refusal`() = runTest {
        val refusal = SpiralRawSendException.IdentityViolations(listOf(UserId("@bob:server.org")))
        val result = publisher().update(bytes, post, editRoom(sendResult = { _, _ -> Result.failure(refusal) }), EventId("\$live"))

        val error = result.exceptionOrNull()
        assertThat(error).isInstanceOf(SpiralAppPublishException.Send::class.java)
        assertThat(error?.cause).isSameInstanceAs(refusal)
    }

    @Test
    fun `an update's edit goes through the caller's send, the room's resolve sheet, and is uploaded once`() = runTest {
        val devices = mapOf(UserId("@bob:server.org") to listOf(DeviceId("NEW")))
        var trusted = false
        var asked = 0
        val room = FakeBaseRoom(
            roomCoroutineScope = backgroundScope,
            spiral = FakeSpiralRoom(
                events = FakeSpiralRoomEvents(
                    postEditContentResult = { _, _, _ -> Result.success("edit") },
                    sendRawResult = { type, content, _ ->
                        sends += type to content
                        if (trusted) Result.success(EventId("\$edit")) else Result.failure(SpiralRawSendException.InsecureDevices(devices))
                    },
                    ignoreDeviceTrustResult = {
                        trusted = true
                        Result.success(Unit)
                    },
                ),
            ),
        )
        val sheet = SpiralSendRefusalSheet { _, _ ->
            asked++
            SpiralRefusalAnswer.SendAnyway
        }

        val result = publisher().update(bytes, post, room, EventId("\$live"), send = SpiralPostRawSend { json ->
            when (val sent = sendThroughRefusals(room, sheet) { room.spiral.events.sendRaw("m.room.message", json) }) {
                is SpiralSent.Sent -> Result.success(sent.eventId)
                SpiralSent.NotNow -> Result.failure(CancellationException("not now"))
                is SpiralSent.Failed -> Result.failure(sent.cause)
            }
        })

        assertThat(result.getOrThrow()).isEqualTo(EventId("\$edit"))
        assertThat(asked).isEqualTo(1)
        assertThat(sends).containsExactly("m.room.message" to "edit", "m.room.message" to "edit").inOrder()
        assertThat(uploads).hasSize(1)
    }

    @Test
    fun `the packed bytes are what is uploaded, once, through the SDK's encrypted upload`() = runTest {
        publisher().publish(bytes, post, room()).getOrThrow()

        assertThat(uploads.single()).isEqualTo(bytes)
    }

    @Test
    fun `a failed upload sends nothing`() = runTest {
        val failure = IllegalStateException("offline")
        val result = publisher(uploadResult = { Result.failure(failure) }).publish(bytes, post, room())

        val error = result.exceptionOrNull()
        assertThat(error).isInstanceOf(SpiralAppPublishException.Upload::class.java)
        assertThat(error?.cause).isSameInstanceAs(failure)
        assertThat(sends).isEmpty()
    }

    @Test
    fun `a post the SDK wouldn't build is refused before the upload, and says which way`() = runTest {
        contentRefusals.forEach { (refusal, failure) ->
            val artifacts = FakeSpiralPostArtifacts(
                openResult = opensByDigest,
                postContentCheckResult = { Result.failure(SpiralPostContentException(refusal)) },
            )
            val result = publisher(artifacts = artifacts).publish(bytes, post, room())

            assertThat(result.exceptionOrNull()).isInstanceOf(failure)
            assertThat(uploads).isEmpty()
            assertThat(sends).isEmpty()
        }
    }

    @Test
    fun `content the SDK refuses once the file is known sends nothing, and says which way`() = runTest {
        contentRefusals.forEach { (refusal, failure) ->
            val artifacts = FakeSpiralPostArtifacts(
                openResult = opensByDigest,
                postContentResult = { _, _ -> Result.failure(SpiralPostContentException(refusal)) },
            )
            val result = publisher(artifacts = artifacts).publish(bytes, post, room())

            assertThat(result.exceptionOrNull()).isInstanceOf(failure)
            assertThat(sends).isEmpty()
        }
    }

    private val contentRefusals = mapOf(
        SpiralPostContentRefusal.TooLarge to SpiralAppPublishException.ContentTooLarge::class.java,
        SpiralPostContentRefusal.NotAPost to SpiralAppPublishException.Content::class.java,
    )

    @Test
    fun `an update the SDK would refuse is refused before the upload`() = runTest {
        SpiralPostEditRefusal.entries.forEach { refusal ->
            val room = editRoom(checkResult = { Result.failure(SpiralPostEditException(refusal)) })
            val error = publisher().update(bytes, post, room, EventId("\$live")).exceptionOrNull()

            assertThat((error as SpiralAppPublishException.EditRefused).refusal).isEqualTo(refusal)
        }
        assertThat(uploads).isEmpty()
        assertThat(edits).isEmpty()
    }

    @Test
    fun `a refused send is the publish's failure, with the refusal, and the upload isn't repeated`() = runTest {
        val refusal = SpiralRawSendException.InsecureDevices(mapOf(UserId("@bob:server.org") to listOf(DeviceId("NEW"))))
        val result = publisher().publish(bytes, post, room(sendResult = { _, _ -> Result.failure(refusal) }))

        val error = result.exceptionOrNull()
        assertThat(error).isInstanceOf(SpiralAppPublishException.Send::class.java)
        assertThat(error?.cause).isSameInstanceAs(refusal)
        assertThat(uploads).hasSize(1)
    }

    @Test
    fun `a caller's own send is used instead of the room's`() = runTest {
        val given = mutableListOf<String>()
        val result = publisher().publish(
            bytes,
            post,
            room(),
            send = SpiralPostRawSend {
                given += it
                Result.success(EventId("\$own"))
            },
        )

        assertThat(result.getOrThrow()).isEqualTo(EventId("\$own"))
        assertThat(given.single()).startsWith("""{"sha256":"${post.sha256}",""")
        assertThat(sends).isEmpty()
    }

    @Test
    fun `through the room's resolve sheet, a yes sends the post again and uploads it once`() = runTest {
        val devices = mapOf(UserId("@bob:server.org") to listOf(DeviceId("NEW")))
        var trusted = false
        val room = FakeBaseRoom(
            roomCoroutineScope = backgroundScope,
            spiral = FakeSpiralRoom(
                events = FakeSpiralRoomEvents(
                    sendRawResult = { type, content, _ ->
                        sends += type to content
                        if (trusted) Result.success(EventId("\$post")) else Result.failure(SpiralRawSendException.InsecureDevices(devices))
                    },
                    ignoreDeviceTrustResult = {
                        trusted = true
                        Result.success(Unit)
                    },
                ),
            ),
        )
        val sheet = SpiralSendRefusalSheet { _, _ -> SpiralRefusalAnswer.SendAnyway }

        // As a draft's publishing sends it
        val result = publisher().publish(bytes, post, room, send = SpiralPostRawSend { json ->
            when (val sent = sendThroughRefusals(room, sheet) { room.spiral.events.sendRaw("m.room.message", json) }) {
                is SpiralSent.Sent -> Result.success(sent.eventId)
                SpiralSent.NotNow -> Result.failure(CancellationException("not now"))
                is SpiralSent.Failed -> Result.failure(sent.cause)
            }
        })

        assertThat(result.getOrThrow()).isEqualTo(EventId("\$post"))
        assertThat(sends).hasSize(2)
        assertThat(sends[0]).isEqualTo(sends[1])
        assertThat(uploads).hasSize(1)
    }

    @Test
    fun `a template is packed by the SDK, and what it packed is uploaded and published under its digest`() = runTest {
        publisher().publishTemplate(manifest, module, "Кубик", room()).getOrThrow()

        val packed = uploads.single()
        assertThat(packed).isEqualTo((manifest + module).toByteArray())
        assertThat(sends.single().second).startsWith("""{"sha256":"${digestOf(packed)}",""")
    }

    @Test
    fun `a template the SDK doesn't pack uploads nothing, and one past every reader's limit says so`() = runTest {
        val refusals = listOf(
            SpiralPackRefusal.ManifestTooLarge to SpiralAppPublishException.Content::class.java,
            SpiralPackRefusal.ManifestUnreadable to SpiralAppPublishException.Content::class.java,
            SpiralPackRefusal.EntryNotNamed to SpiralAppPublishException.Content::class.java,
            SpiralPackRefusal.SourceNotUtf8 to SpiralAppPublishException.Content::class.java,
            SpiralPackRefusal.TooLarge(TWO_MIB + 1L) to SpiralAppPublishException.TooLarge::class.java,
        )
        for ((refusal, failure) in refusals) {
            val refusing = FakeSpiralPostArtifacts(packTemplateResult = { _, _, _ -> Result.failure(SpiralPackRefusedException(refusal)) })
            val error = publisher(artifacts = refusing).publishTemplate(manifest, module, "X", room()).exceptionOrNull()
            assertThat(error).isInstanceOf(failure)
            if (error is SpiralAppPublishException.TooLarge) assertThat(error.byteCount).isEqualTo(TWO_MIB + 1)
        }
        assertThat(uploads).isEmpty()
        assertThat(sends).isEmpty()
    }

    @Test
    fun `a post the SDK says no reader opens is refused before the upload`() = runTest {
        val packed = ByteArray(10)
        val asked = mutableListOf<Long>()
        val refusing = { byteCount: Long ->
            asked += byteCount
            false
        }
        val result = publisher(opens = refusing).publish(packed, post.copy(sha256 = digestOf(packed)), room())

        val error = result.exceptionOrNull()
        assertThat(error).isInstanceOf(SpiralAppPublishException.TooLarge::class.java)
        assertThat((error as SpiralAppPublishException.TooLarge).byteCount).isEqualTo(10)
        assertThat(asked).containsExactly(10L)
        assertThat(uploads).isEmpty()
        assertThat(sends).isEmpty()
    }

    @Test
    fun `a post the SDK says every reader opens goes out, whatever its size`() = runTest {
        val packed = ByteArray(TWO_MIB + 1)
        publisher(opens = { it == TWO_MIB + 1L }).publish(packed, post.copy(sha256 = digestOf(packed)), room()).getOrThrow()

        assertThat(uploads.single().size).isEqualTo(TWO_MIB + 1)
    }

    @Test
    fun `bytes the SDK's open refuses under the post's digest are refused before the upload`() = runTest {
        val result = publisher().publish(bytes, post.copy(sha256 = digestOf(byteArrayOf(4))), room())

        assertThat(result.exceptionOrNull()).isInstanceOf(SpiralAppPublishException.Unopenable::class.java)
        assertThat(uploads).isEmpty()
        assertThat(sends).isEmpty()
        // The claim goes to the SDK as the post names it: its case is the SDK's rule, not the app's
        publisher().publish(bytes, post.copy(sha256 = post.sha256.uppercase()), room()).getOrThrow()
        assertThat(claims.last()).isEqualTo(post.sha256.uppercase())
    }

    @Test
    fun `bytes the SDK's open says no reader opens are too large, and nothing is uploaded`() = runTest {
        val tooLarge = FakeSpiralPostArtifacts(openResult = { packed, _ -> SpiralArtifactOpening.TooLarge(packed.size.toLong()) })
        val result = publisher(artifacts = tooLarge).publish(bytes, post, room())

        assertThat((result.exceptionOrNull() as SpiralAppPublishException.TooLarge).byteCount).isEqualTo(bytes.size)
        assertThat(uploads).isEmpty()
    }

    @Test
    fun `a template the SDK failed to pack, not a refusal, is the publisher's failure and uploads nothing`() = runTest {
        val panic = IllegalStateException("panic")
        val failing = FakeSpiralPostArtifacts(packTemplateResult = { _, _, _ -> Result.failure(panic) })
        val error = publisher(artifacts = failing).publishTemplate(manifest, module, "Dice", room()).exceptionOrNull()

        assertThat(error).isInstanceOf(SpiralAppPublishException.SdkFailed::class.java)
        assertThat(error?.cause).isSameInstanceAs(panic)
        assertThat(uploads).isEmpty()
        assertThat(sends).isEmpty()
    }

    @Test
    fun `a failure of the SDK's open is the publisher's failure, and nothing is uploaded`() = runTest {
        val panic = IllegalStateException("panic")
        val failing = FakeSpiralPostArtifacts(openResult = { _, _ -> throw panic })
        val error = publisher(artifacts = failing).publish(bytes, post, room()).exceptionOrNull()

        assertThat(error).isInstanceOf(SpiralAppPublishException.SdkFailed::class.java)
        assertThat(error?.cause).isSameInstanceAs(panic)
        assertThat(uploads).isEmpty()
        assertThat(sends).isEmpty()
    }

    @Test
    fun `a cancelled upload or send is a cancellation, not a failure to publish`() = runTest {
        val thrown = publisher(uploadResult = { throw CancellationException("gone") })
        assertThat(cancelled { thrown.publish(bytes, post, room()) }).isTrue()
        val returned = publisher(uploadResult = { Result.failure(CancellationException("gone")) })
        assertThat(cancelled { returned.publish(bytes, post, room()) }).isTrue()
        val sending = publisher()
        val cancelledSend = room(sendResult = { _, _ -> Result.failure(CancellationException("gone")) })
        assertThat(cancelled { sending.publish(bytes, post, cancelledSend) }).isTrue()
        val throwingSend = room(sendResult = { _, _ -> throw CancellationException("gone") })
        assertThat(cancelled { sending.publish(bytes, post, throwingSend) }).isTrue()
    }

    @Test
    fun `the log holds neither the key nor the post`() = runTest {
        val lines = mutableListOf<String>()
        Timber.plant(object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                lines += message
            }
        })
        publisher().publishTemplate(manifest, module, "Кубик", room()).getOrThrow()
        publisher().publish(bytes, post, room(sendResult = { _, _ -> Result.failure(SpiralRawSendException.Other("no")) }))

        assertThat(lines).isNotEmpty()
        for (line in lines) {
            assertThat(line).doesNotContain("k-secret")
            assertThat(line).doesNotContain("Кубик")
            assertThat(line).doesNotContain("Табло")
            assertThat(line).doesNotContain("Dice")
        }
    }

    private companion object {
        const val TWO_MIB = 2 * 1024 * 1024

        // Test data: the digest a post would name, the SDK's rule computed here only to fake its answer
        fun digestOf(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
