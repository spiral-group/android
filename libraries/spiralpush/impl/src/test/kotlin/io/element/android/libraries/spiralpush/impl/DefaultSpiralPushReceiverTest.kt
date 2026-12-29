/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.FeedActivityEntry
import io.element.android.libraries.agentplatform.api.model.FeedActivityPage
import io.element.android.libraries.agentplatform.api.model.FeedAuthor
import io.element.android.libraries.agentplatform.api.rest.FeedApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeFeedApi
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.push.impl.notifications.DefaultNotificationDisplayer
import io.element.android.libraries.push.impl.notifications.NotificationDisplayer
import io.element.android.libraries.push.test.test.FakePushHandler
import io.element.android.libraries.pushstore.test.userpushstore.clientsecret.FakePushClientSecret
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.libraries.spiralpush.api.SpiralNotificationChannels
import io.element.android.libraries.spiralpush.api.SpiralOnScreen
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.libraries.spiralpush.impl.feed.FeedPushNamer
import io.element.android.libraries.spiralpush.impl.notifications.DefaultSpiralOnScreen
import io.element.android.libraries.spiralpush.impl.notifications.SpiralNotificationTags
import io.element.android.libraries.spiralpush.impl.notifications.createSpiralNotificationPresenter
import io.element.android.libraries.spiralpush.impl.registration.FakeSpiralPushDevices
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.services.toolbox.test.sdk.FakeBuildVersionSdkIntProvider
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

internal const val ALICE = "@alice:spiral.md"
internal const val BOB = "@bob:spiral.md"

/** From the push's data to the shade, with the system's own notification manager (W1 § 15.5–15.7, A13 § 12 A). */
private const val NOW = 1_800_000_000_000L

class DefaultSpiralPushReceiverTest : RobolectricTest() {
    private val context = RuntimeEnvironment.getApplication()
    private val system = context.getSystemService(NotificationManager::class.java)

    @Before
    fun grant() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val secrets = mapOf("alice-cs" to SessionId(ALICE), "bob-cs" to SessionId(BOB))

    private fun TestScope.aReceiver(
        sessions: List<String> = listOf(ALICE, BOB),
        sessionStore: SessionStore = InMemorySessionStore(sessions.map { aSessionData(sessionId = it) }),
        knownSecrets: Map<String, SessionId> = secrets,
        signingOut: Set<String> = emptySet(),
        isSigningOut: (SessionId) -> Boolean = { it.value in signingOut },
        allowed: Boolean = true,
        pin: Boolean = false,
        onScreen: SpiralOnScreen = DefaultSpiralOnScreen(),
        foreground: Boolean = false,
        sdk: Int = 36,
        later: (SessionId) -> Unit = {},
        handleInvalid: (String, String) -> Unit = { _, _ -> },
        sessionObserver: FakeSessionObserver = FakeSessionObserver(),
        actions: List<NotificationCompat.Action> = emptyList(),
        feed: FeedApi = FakeFeedApi(getActivityResult = { _, _ -> AgentPlatformResult.Failure(AgentPlatformError.Http(status = 503)) }),
        displayer: NotificationDisplayer? = null,
        lockScreenService: FakeLockScreenService? = null,
        notificationsAllowed: FakeSpiralNotificationsAllowed? = null,
        channels: SpiralNotificationChannels = SpiralNotificationChannels { },
        restore: (SessionId) -> Result<MatrixClient> = { Result.success(FakeMatrixClient(sessionId = it)) },
        syncing: FakeAppForegroundStateService = FakeAppForegroundStateService(),
    ) = DefaultSpiralPushReceiver(
        pushHandler = FakePushHandler(handleInvalidResult = handleInvalid),
        pushClientSecret = FakePushClientSecret(getUserIdFromSecretResult = { knownSecrets[it] }),
        sessionStore = sessionStore,
        spiralPushDevices = FakeSpiralPushDevices(laterResult = later, isSigningOutResult = isSigningOut),
        notificationsAllowed = notificationsAllowed ?: FakeSpiralNotificationsAllowed(allowed = allowed),
        lockScreenService = lockScreenService ?: FakeLockScreenService().apply { setIsPinSetup(pin) },
        onScreen = onScreen,
        appForegroundStateService = FakeAppForegroundStateService(initialForegroundValue = foreground),
        buildVersionSdkIntProvider = FakeBuildVersionSdkIntProvider(sdk),
        channels = channels,
        presenter = createSpiralNotificationPresenter(context, sessionObserver = sessionObserver, actions = actions, displayer = displayer),
        namer = FeedPushNamer(
            matrixClientProvider = FakeMatrixClientProvider(),
            agentPlatformClientFactory = { FakeAgentPlatformClient(feed = feed) },
            appCoroutineScope = backgroundScope,
            sessionObserver = sessionObserver,
        ),
        deletedMessages = SpiralDeletedMessages(sessionStore, FakeMatrixClientProvider(restore), syncing),
        systemClock = FakeSystemClock(epochMillisResult = NOW),
        appCoroutineScope = backgroundScope,
    )

    private fun posted(): List<Posted> = system.activeNotifications.map { Posted(it.tag, it.id, it.notification) }

    private data class Posted(val tag: String, val id: Int, val notification: Notification) {
        val channel: String get() = notification.channelId
        val text: String? get() = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val title: String? get() = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val group: String? get() = notification.group
    }

    private fun push(kind: String, id: String, cs: String? = "alice-cs", vararg more: Pair<String, String>): Map<String, String?> = buildMap {
        put("spiral_version", "1")
        put("spiral_kind", kind)
        put("spiral_id", id)
        cs?.let { put("cs", it) }
        put("event_id", "\$spiral-$id")
        put("room_id", "!spiral-$kind:spiral.internal")
        putAll(more)
    }

    /** The fakes answer after a virtual millisecond, in the app's scope, which advanceUntilIdle doesn't wait for. */
    private fun TestScope.answered() {
        advanceTimeBy(10.milliseconds)
        runCurrent()
    }

    private data class Row(val data: Map<String, String?>, val channel: String, val tag: String, val text: String, val group: String?, val category: String?)

    @Test
    fun `each kind is posted on its channel and tag, with its words, group and category`() = runTest {
        val receiver = aReceiver()
        val feed = "$ALICE|spiral.feed"
        val rows = listOf(
            Row(
                push("approval", "a1", more = arrayOf("spiral_reason" to "personal_agent_first_contact")),
                SpiralChannels.APPROVALS,
                "spiral|$ALICE|approval|a1",
                "Someone new wrote to your agent. Review its reply before it goes out.",
                null,
                Notification.CATEGORY_REMINDER,
            ),
            Row(
                push("approval", "a2", more = arrayOf("spiral_reason" to "block_sender")),
                SpiralChannels.APPROVALS,
                "spiral|$ALICE|approval|a2",
                "Your agent wants to block someone. Tap to review.",
                null,
                Notification.CATEGORY_REMINDER,
            ),
            Row(
                push("approval", "a3", more = arrayOf("spiral_reason" to "newer")),
                SpiralChannels.APPROVALS,
                "spiral|$ALICE|approval|a3",
                "Your agent is waiting for your OK on a message. Tap to review.",
                null,
                Notification.CATEGORY_REMINDER,
            ),
            Row(push("feed_notice", "n1"), SpiralChannels.FEED, "spiral|$ALICE|feed_notice|n1", "You have a new notice about the feed", feed, null),
            Row(
                push("feed_like", "P1", more = arrayOf("spiral_group" to "2026-10-30")),
                SpiralChannels.FEED,
                "spiral|$ALICE|feed|like:p1:2026-10-30",
                "Someone liked your post",
                feed,
                Notification.CATEGORY_SOCIAL,
            ),
            Row(
                push("feed_comment", "c1", more = arrayOf("spiral_post" to "p1")),
                SpiralChannels.FEED,
                "spiral|$ALICE|feed|comment:c1",
                "Someone commented on your post",
                feed,
                Notification.CATEGORY_SOCIAL,
            ),
            Row(
                push("feed_reply", "c2", more = arrayOf("spiral_post" to "p1")),
                SpiralChannels.FEED,
                "spiral|$ALICE|feed|reply:c2",
                "Someone replied to your comment",
                feed,
                Notification.CATEGORY_SOCIAL,
            ),
            Row(push("future-kind", "x"), SpiralChannels.FEED, "spiral|$ALICE|update", "Update the app to see this.", feed, null),
        )
        for (row in rows) receiver.receive(row.data, "Firebase", sentAtMillis = null)
        // The feed's engagement is named first; the platform answers 503 here: their generic words
        answered()

        val summary = SpiralNotificationTags.feedSummary(SessionId(ALICE))
        val shown = posted().filterNot { it.tag == summary }.associateBy { it.tag }
        assertThat(shown.keys).containsExactlyElementsIn(rows.map { it.tag })
        for (row in rows) {
            val notification = shown.getValue(row.tag)
            assertThat(notification.id).isEqualTo(SpiralNotificationTags.NOTIFICATION_ID)
            assertThat(notification.channel).isEqualTo(row.channel)
            assertThat(notification.title).isEqualTo("Spiral")
            assertThat(notification.text).isEqualTo(row.text)
            assertThat(notification.group).isEqualTo(row.group)
            assertThat(notification.notification.category).isEqualTo(row.category)
            // No Approve and Reject until A19-3 draws them
            assertThat(notification.notification.actions).isNull()
            // Approvals stay off watches
            assertThat(notification.notification.flags and Notification.FLAG_LOCAL_ONLY != 0).isEqualTo(row.channel == SpiralChannels.APPROVALS)
        }
        // More than one feed child: their summary
        assertThat(posted().map { it.tag }).contains(summary)
    }

    // A13 § 9.4: Firebase dropped what it kept; every account syncs once, and nothing that fails gets out of the receiver
    @Test
    fun `dropped messages sync every account once, and a failure to restore never throws`() = runTest {
        val syncing = FakeAppForegroundStateService(initialForegroundValue = false)
        val restored = mutableListOf<SessionId>()
        val receiver = aReceiver(
            restore = {
                restored += it
                Result.success(FakeMatrixClient(sessionId = it))
            },
            syncing = syncing,
        )
        val seen = mutableListOf<Boolean>()
        val watch = launch { syncing.isSyncingNotificationEvent.collect { seen += it } }
        runCurrent()
        receiver.onDeletedMessages()
        runCurrent()
        watch.cancel()
        assertThat(restored).containsExactly(SessionId(ALICE), SessionId(BOB))
        assertThat(seen).containsExactly(false, true, false).inOrder()

        val throwing = FakeAppForegroundStateService(initialForegroundValue = false)
        aReceiver(restore = { error("boom") }, syncing = throwing).onDeletedMessages()
        assertThat(throwing.isSyncingNotificationEvent.value).isFalse()
    }

    @Test
    fun `a secret no signed-in session holds shows nothing`() = runTest {
        val approval = push("approval", "a1", cs = "alice-cs")
        // Unknown to the push store: a secret reset at sign-out, or never this phone's
        aReceiver(knownSecrets = emptyMap()).receive(approval, "Firebase", sentAtMillis = null)
        // Still known to the push store but the session is gone: a row the platform kept after a removal that didn't end, the
        // sign-out having gone through
        aReceiver(sessions = listOf(BOB)).receive(approval, "Firebase", sentAtMillis = null)
        // No secret at all: no account is guessed
        aReceiver().receive(push("approval", "a1", cs = null), "Firebase", sentAtMillis = null)
        assertThat(posted()).isEmpty()
    }

    // The platform stopped sending it on 2026-12-22; one Firebase kept arrives later, or a server not updated yet sends it
    @Test
    fun `a push about verifying an agent shows nothing and is no bad push`() = runTest {
        aReceiver(handleInvalid = { _, _ -> lambdaError() }).receive(push("verification", "v1"), "Firebase", sentAtMillis = null)
        assertThat(posted()).isEmpty()
    }

    @Test
    fun `a push that comes during a sign-out shows nothing, and the other account's still shows`() = runTest {
        val receiver = aReceiver(signingOut = setOf(ALICE))
        receiver.receive(push("approval", "a1", cs = "alice-cs"), "Firebase", sentAtMillis = null)
        receiver.receive(push("approval", "b1", cs = "bob-cs"), "Firebase", sentAtMillis = null)
        assertThat(posted().map { it.tag }).containsExactly("spiral|$BOB|approval|b1")
    }

    @Test
    fun `notifications not allowed show nothing and bring the registry in line`() = runTest {
        val later = lambdaRecorder<SessionId, Unit> { }
        aReceiver(allowed = false, later = later).receive(push("feed_notice", "n1"), "Firebase", sentAtMillis = null)
        assertThat(posted()).isEmpty()
        later.assertions().isCalledOnce().with(value(SessionId(ALICE)))
    }

    @Test
    fun `an approval pushed more than a day ago has no buttons, its tap opens the card`() = runTest {
        val approve = NotificationCompat.Action(0, "Approve", null)
        val receiver = aReceiver(actions = listOf(approve))
        receiver.receive(push("approval", "fresh"), "Firebase", sentAtMillis = NOW - 23.hours.inWholeMilliseconds)
        receiver.receive(push("approval", "stale"), "Firebase", sentAtMillis = NOW - 24.hours.inWholeMilliseconds - 1)
        // The provider didn't say when: the buttons stay, the server answers a closed card as closed
        receiver.receive(push("approval", "untold"), "Firebase", sentAtMillis = null)
        val actions = posted().associate { it.tag.substringAfterLast('|') to it.notification.actions?.size }
        assertThat(actions).containsExactly("fresh", 1, "stale", null, "untold", 1)
    }

    @Test
    fun `with the app PIN on an approval has its generic words and no buttons`() = runTest {
        val approve = NotificationCompat.Action(0, "Approve", null)
        val approval = push("approval", "a1", more = arrayOf("spiral_reason" to "cold_outreach_first_contact"))

        aReceiver(pin = true, actions = listOf(approve)).receive(approval, "Firebase", sentAtMillis = null)
        val locked = posted().single()
        assertThat(locked.text).isEqualTo("Your agent wants to write to someone for the first time. Tap to review.")
        assertThat(locked.notification.actions).isNull()

        // Without the PIN the buttons A19-3 gives are drawn; never on a block request, nor below Android 12
        aReceiver(actions = listOf(approve)).receive(approval, "Firebase", sentAtMillis = null)
        assertThat(posted().single().notification.actions.map { it.title.toString() }).containsExactly("Approve")
        aReceiver(actions = listOf(approve)).receive(push("approval", "a2", more = arrayOf("spiral_reason" to "block_sender")), "Firebase", sentAtMillis = null)
        aReceiver(actions = listOf(approve), sdk = 30).receive(push("approval", "a3"), "Firebase", sentAtMillis = null)
        assertThat(posted().filter { it.tag != "spiral|$ALICE|approval|a1" }.map { it.notification.actions }).containsExactly(null, null)
    }

    @Test
    fun `what is on screen for the account isn't shown, the same in the background is`() = runTest {
        val onScreen = DefaultSpiralOnScreen().apply { show(SessionId(ALICE), SpiralTarget.Approval("a1")) }
        aReceiver(onScreen = onScreen, foreground = true).receive(push("approval", "a1"), "Firebase", sentAtMillis = null)
        assertThat(posted()).isEmpty()
        // Another approval, the same one for another account, and the same one with the app in the background
        aReceiver(onScreen = onScreen, foreground = true).receive(push("approval", "a2"), "Firebase", sentAtMillis = null)
        aReceiver(onScreen = onScreen, foreground = true).receive(push("approval", "a1", cs = "bob-cs"), "Firebase", sentAtMillis = null)
        aReceiver(onScreen = onScreen, foreground = false).receive(push("approval", "a1"), "Firebase", sentAtMillis = null)
        assertThat(posted().map { it.tag }).containsExactly("spiral|$ALICE|approval|a2", "spiral|$BOB|approval|a1", "spiral|$ALICE|approval|a1")
    }

    @Test
    fun `an open post hides its like, comment and reply, the notices list a notice`() = runTest {
        val onScreen = DefaultSpiralOnScreen()
        val receiver = aReceiver(onScreen = onScreen, foreground = true)
        onScreen.show(SessionId(ALICE), SpiralTarget.Post("p1"))
        receiver.receive(push("feed_like", "P1", more = arrayOf("spiral_group" to "2026-10-30")), "Firebase", sentAtMillis = null)
        receiver.receive(push("feed_comment", "c1", more = arrayOf("spiral_post" to "p1")), "Firebase", sentAtMillis = null)
        receiver.receive(push("feed_notice", "n1"), "Firebase", sentAtMillis = null)
        onScreen.show(SessionId(ALICE), SpiralTarget.Notices)
        receiver.receive(push("feed_notice", "n2"), "Firebase", sentAtMillis = null)
        runCurrent()
        assertThat(posted().map { it.tag }).containsExactly("spiral|$ALICE|feed_notice|n1")
    }

    @Test
    fun `the same push again replaces its notification and alerts once`() = runTest {
        val receiver = aReceiver()
        receiver.receive(push("approval", "a1"), "Firebase", sentAtMillis = null)
        receiver.receive(push("approval", "a1"), "Firebase", sentAtMillis = null)
        val shown = posted().single()
        assertThat(shown.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE).isNotEqualTo(0)
        assertThat(shown.notification.flags and Notification.FLAG_AUTO_CANCEL).isNotEqualTo(0)
    }

    @Test
    fun `unreadable data is counted by its keys, never its values, and shows nothing`() = runTest {
        val handleInvalid = lambdaRecorder<String, String, Unit> { _, _ -> }
        aReceiver(handleInvalid = handleInvalid).receive(
            mapOf("spiral_kind" to "approval", "spiral_id" to "", "cs" to "alice-cs"),
            "Firebase",
            sentAtMillis = null,
        )
        handleInvalid.assertions().isCalledOnce().with(value("Firebase"), value("cs, spiral_id, spiral_kind"))
        assertThat(posted()).isEmpty()
    }

    @Test
    fun `a badge update shows and counts nothing`() = runTest {
        val handleInvalid = lambdaRecorder<String, String, Unit> { _, _ -> }
        aReceiver(handleInvalid = handleInvalid).receive(
            mapOf("cs" to "alice-cs", "sender" to "", "prio" to "high", "unread" to "3"),
            "Firebase",
            sentAtMillis = null,
        )
        handleInvalid.assertions().isNeverCalled()
        assertThat(posted()).isEmpty()
    }

    @Test
    fun `ours is claimed, a Matrix push and the loop-back test are not`() = runTest {
        val receiver = aReceiver()
        assertThat(receiver.claims(mapOf("spiral_kind" to "approval", "spiral_id" to "a1"))).isTrue()
        assertThat(receiver.claims(mapOf("cs" to "s", "sender" to "", "unread" to "3"))).isTrue()
        assertThat(receiver.claims(mapOf("event_id" to "\$e", "room_id" to "!r:spiral.md", "cs" to "s"))).isFalse()
        assertThat(receiver.claims(mapOf("event_id" to "\$THIS_IS_A_FAKE_EVENT_ID", "room_id" to "!room:domain", "cs" to "A_FAKE_SECRET"))).isFalse()
    }

    @Test
    fun `a failure never reaches the caller`() = runTest {
        val receiver = aReceiver(handleInvalid = { _, _ -> error("the push database is gone") })
        receiver.receive(mapOf("spiral_kind" to ""), "Firebase", sentAtMillis = null)
    }

    private fun activity(vararg entries: FeedActivityEntry) = AgentPlatformResult.Success(FeedActivityPage(items = entries.toList(), unread = 0))

    private fun anEntry(id: String, kind: String, total: Int = 1, preview: String? = null, sensitive: Boolean = false, name: String? = "Taras") =
        FeedActivityEntry(
            actors = listOf(FeedAuthor(mxid = "@taras:spiral.md", official = false, name = name)),
            at = Instant.fromEpochMilliseconds(0),
            id = id,
            kind = kind,
            postId = "p1",
            postPreview = "",
            sensitive = sensitive,
            total = total,
            unread = true,
            preview = preview,
        )

    private val like = push("feed_like", "P1", more = arrayOf("spiral_group" to "2026-10-30"))
    private val likeTag = "spiral|$ALICE|feed|like:p1:2026-10-30"

    /** A feed whose activity answers only when [answer] is completed. */
    private class SlowFeed(val answer: CompletableDeferred<AgentPlatformResult<FeedActivityPage>> = CompletableDeferred()) : FeedApi by FakeFeedApi() {
        var reads = 0

        override suspend fun getActivity(cursor: String?, limit: Int?): AgentPlatformResult<FeedActivityPage> {
            reads++
            return answer.await()
        }
    }

    private class CountingDisplayer(private val inner: NotificationDisplayer) : NotificationDisplayer by inner {
        val shown = mutableListOf<String?>()

        override fun showNotification(tag: String?, id: Int, notification: Notification): Boolean {
            shown += tag
            return inner.showNotification(tag, id, notification)
        }
    }

    private fun countingDisplayer() = CountingDisplayer(DefaultNotificationDisplayer(context, NotificationManagerCompat.from(context)))

    @Test
    fun `a feed push is named from the activity and posted once, with its names`() = runTest {
        val feed = SlowFeed()
        val displayer = countingDisplayer()
        val receiver = aReceiver(feed = feed, displayer = displayer)
        receiver.receive(like, "Firebase", sentAtMillis = null)
        runCurrent()
        // Nothing yet: posted once, when named
        assertThat(posted()).isEmpty()
        feed.answer.complete(activity(anEntry("like:P1:2026-10-30", "like", total = 3), anEntry("comment:c9", "comment", preview = "x")))
        runCurrent()
        assertThat(posted().single().text).isEqualTo("Taras and 2 others liked your post")
        assertThat(displayer.shown).containsExactly(likeTag)
        assertThat(feed.reads).isEqualTo(1)
    }

    @Test
    fun `naming frees the provider's thread, a push behind a like is posted while the like is still read`() = runTest {
        val feed = SlowFeed()
        val receiver = aReceiver(feed = feed)
        // Both return at once, as FCM's one thread needs
        receiver.receive(like, "Firebase", sentAtMillis = null)
        receiver.receive(push("approval", "a1"), "Firebase", sentAtMillis = null)
        assertThat(posted().map { it.tag }).containsExactly("spiral|$ALICE|approval|a1")
        feed.answer.complete(activity())
        runCurrent()
        assertThat(posted().map { it.tag }).containsExactly("spiral|$ALICE|approval|a1", likeTag)
    }

    @Test
    fun `a read past the budget leaves the generic words, posted once, and a late answer posts nothing more`() = runTest {
        val feed = SlowFeed()
        val displayer = countingDisplayer()
        aReceiver(feed = feed, displayer = displayer).receive(like, "Firebase", sentAtMillis = null)
        advanceTimeBy(FeedPushNamer.BUDGET - 1.milliseconds)
        assertThat(posted()).isEmpty()
        advanceTimeBy(2.milliseconds)
        assertThat(posted().single().text).isEqualTo("Someone liked your post")
        feed.answer.complete(activity(anEntry("like:P1:2026-10-30", "like")))
        runCurrent()
        assertThat(displayer.shown).containsExactly(likeTag)
        assertThat(posted().single().text).isEqualTo("Someone liked your post")
    }

    @Test
    fun `a failed read, an entry not on the page and a sensitive one leave the generic words`() = runTest {
        aReceiver().receive(like, "Firebase", sentAtMillis = null)
        aReceiver(feed = FakeFeedApi(getActivityResult = { _, _ -> activity(anEntry("like:other:2026-10-30", "like")) }))
            .receive(push("feed_comment", "c1", more = arrayOf("spiral_post" to "p1")), "Firebase", sentAtMillis = null)
        aReceiver(feed = FakeFeedApi(getActivityResult = { _, _ -> activity(anEntry("reply:c2", "reply", preview = "x", sensitive = true)) }))
            .receive(push("feed_reply", "c2", more = arrayOf("spiral_post" to "p1")), "Firebase", sentAtMillis = null)
        answered()
        assertThat(posted().filterNot { it.tag.endsWith("summary") }.map { it.text }).containsExactly(
            "Someone liked your post",
            "Someone commented on your post",
            "Someone replied to your comment",
        )
    }

    @Test
    fun `a comment is named with its preview and its context`() = runTest {
        val feed = FakeFeedApi(getActivityResult = { _, _ -> activity(anEntry("comment:c1", "comment", preview = "so true", name = null)) })
        aReceiver(feed = feed).receive(push("feed_comment", "c1", more = arrayOf("spiral_post" to "p1")), "Firebase", sentAtMillis = null)
        answered()
        val comment = posted().single().notification.extras
        assertThat(comment.getCharSequence(Notification.EXTRA_TEXT).toString()).isEqualTo("taras: so true")
        assertThat(comment.getCharSequence(Notification.EXTRA_SUB_TEXT).toString()).isEqualTo("Comment on your post")
    }

    @Test
    fun `with the app PIN on nothing is read and the words are generic`() = runTest {
        val feed = SlowFeed()
        aReceiver(feed = feed, pin = true).receive(like, "Firebase", sentAtMillis = null)
        runCurrent()
        assertThat(feed.reads).isEqualTo(0)
        assertThat(posted().single().text).isEqualTo("Someone liked your post")
    }

    @Test
    fun `a sign-out while a push is named posts nothing`() = runTest {
        val feed = SlowFeed()
        val sessions = InMemorySessionStore(listOf(aSessionData(sessionId = ALICE)))
        val receiver = aReceiver(feed = feed, sessionStore = sessions)
        receiver.receive(like, "Firebase", sentAtMillis = null)
        runCurrent()
        sessions.removeSession(ALICE)
        feed.answer.complete(activity(anEntry("like:P1:2026-10-30", "like")))
        runCurrent()
        assertThat(posted()).isEmpty()
    }

    /** A feed whose reads answer in turn: the first [answers] given, then each next one. */
    private class FeedInTurns(vararg answers: CompletableDeferred<AgentPlatformResult<FeedActivityPage>>) : FeedApi by FakeFeedApi() {
        private val queue = ArrayDeque(answers.toList())

        override suspend fun getActivity(cursor: String?, limit: Int?): AgentPlatformResult<FeedActivityPage> = queue.removeFirst().await()
    }

    @Test
    fun `per tag the newest push wins, so a late generic post never overwrites a newer named one`() = runTest {
        val first = CompletableDeferred<AgentPlatformResult<FeedActivityPage>>()
        val second = CompletableDeferred<AgentPlatformResult<FeedActivityPage>>(activity(anEntry("comment:c1", "comment", preview = "so true")))
        val displayer = countingDisplayer()
        val receiver = aReceiver(feed = FeedInTurns(first, second), displayer = displayer)
        val comment = push("feed_comment", "c1", more = arrayOf("spiral_post" to "p1"))
        // The comment, then its redelivery: the first read hangs, the second is named at once
        receiver.receive(comment, "Firebase", sentAtMillis = null)
        receiver.receive(comment, "Firebase", sentAtMillis = null)
        answered()
        assertThat(posted().single().text).isEqualTo("Taras: so true")
        // The first one's budget passes: its generic words would have replaced the names
        advanceTimeBy(FeedPushNamer.BUDGET)
        runCurrent()
        assertThat(posted().single().text).isEqualTo("Taras: so true")
        assertThat(displayer.shown).containsExactly("spiral|$ALICE|feed|comment:c1")
    }

    @Test
    fun `a push posted at once takes its tag from an older one still named`() = runTest {
        val feed = SlowFeed()
        val displayer = countingDisplayer()
        val pinned = FakeLockScreenService()
        val receiver = aReceiver(feed = feed, displayer = displayer, lockScreenService = pinned)
        receiver.receive(like, "Firebase", sentAtMillis = null)
        runCurrent()
        // The PIN is set: the same like again is posted at once, generic; the first one's names come later and change nothing
        pinned.setIsPinSetup(true)
        receiver.receive(like, "Firebase", sentAtMillis = null)
        feed.answer.complete(activity(anEntry("like:P1:2026-10-30", "like", total = 3)))
        runCurrent()
        assertThat(posted().single().text).isEqualTo("Someone liked your post")
        assertThat(displayer.shown).containsExactly(likeTag)
    }

    @Test
    fun `a sign-out that begins between the reads leaves nothing in the shade`() = runTest {
        var reads = 0
        // Not signing out when the rule asks, signing out right after
        aReceiver(isSigningOut = { reads++ > 0 }).receive(push("approval", "a1"), "Firebase", sentAtMillis = null)
        assertThat(posted()).isEmpty()
    }

    @Test
    fun `a session that ends while its push is posted leaves nothing in the shade`() = runTest {
        val store = InMemorySessionStore(listOf(aSessionData(sessionId = ALICE)))
        var reads = 0
        // There when the rule asks, gone right after: the sign-out has finished
        val ending = object : SessionStore by store {
            override suspend fun getSession(sessionId: String) = if (reads++ == 0) store.getSession(sessionId) else null
        }
        aReceiver(sessionStore = ending).receive(push("approval", "a1"), "Firebase", sentAtMillis = null)
        assertThat(posted()).isEmpty()
    }

    @Test
    fun `the PIN set while a push is named gives its generic words, no name and no preview`() = runTest {
        val feed = SlowFeed()
        val lock = FakeLockScreenService()
        aReceiver(feed = feed, lockScreenService = lock).receive(
            push("feed_comment", "c1", more = arrayOf("spiral_post" to "p1")),
            "Firebase",
            sentAtMillis = null,
        )
        runCurrent()
        lock.setIsPinSetup(true)
        feed.answer.complete(activity(anEntry("comment:c1", "comment", preview = "so true")))
        runCurrent()
        val shown = posted().single().notification.extras
        assertThat(shown.getCharSequence(Notification.EXTRA_TEXT).toString()).isEqualTo("Someone commented on your post")
        assertThat(shown.getCharSequence(Notification.EXTRA_SUB_TEXT)).isNull()
        assertThat(shown.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()).doesNotContain("so true")
    }

    @Test
    fun `the post opened while its like is named posts nothing`() = runTest {
        val feed = SlowFeed()
        val onScreen = DefaultSpiralOnScreen()
        aReceiver(feed = feed, onScreen = onScreen, foreground = true).receive(like, "Firebase", sentAtMillis = null)
        runCurrent()
        onScreen.show(SessionId(ALICE), SpiralTarget.Post("p1"))
        feed.answer.complete(activity(anEntry("like:P1:2026-10-30", "like")))
        runCurrent()
        assertThat(posted()).isEmpty()
    }

    @Test
    fun `a newer turn given up lets the older one post`() = runTest {
        val first = CompletableDeferred<AgentPlatformResult<FeedActivityPage>>()
        val second = CompletableDeferred<AgentPlatformResult<FeedActivityPage>>()
        val onScreen = DefaultSpiralOnScreen()
        val receiver = aReceiver(feed = FeedInTurns(first, second), onScreen = onScreen, foreground = true)
        receiver.receive(like, "Firebase", sentAtMillis = null)
        receiver.receive(like, "Firebase", sentAtMillis = null)
        runCurrent()
        // The post is on screen for a moment: the second like gives up its turn
        onScreen.show(SessionId(ALICE), SpiralTarget.Post("p1"))
        second.complete(activity())
        runCurrent()
        onScreen.hide(SessionId(ALICE), SpiralTarget.Post("p1"))
        // The first one comes back: it is the newest still in flight, and posts
        first.complete(activity(anEntry("like:P1:2026-10-30", "like", total = 2)))
        runCurrent()
        assertThat(posted().single().text).isEqualTo("Taras and 1 other liked your post")
    }

    @Test
    fun `a turn given up by a throw lets the older one post`() = runTest {
        val first = CompletableDeferred<AgentPlatformResult<FeedActivityPage>>()
        val lock = FakeLockScreenService()
        var creates = 0
        val receiver = aReceiver(feed = FeedInTurns(first), lockScreenService = lock, channels = { if (creates++ == 0) error("no channels") })
        receiver.receive(like, "Firebase", sentAtMillis = null)
        runCurrent()
        // The same like again, posted at once with the PIN on: its post throws on the channels
        lock.setIsPinSetup(true)
        receiver.receive(like, "Firebase", sentAtMillis = null)
        lock.setIsPinSetup(false)
        first.complete(activity())
        runCurrent()
        assertThat(posted().map { it.tag }).containsExactly(likeTag)
    }

    @Test
    fun `a sign-out supersedes a push still named`() = runTest {
        val feed = SlowFeed()
        val sessionObserver = FakeSessionObserver()
        val receiver = aReceiver(feed = feed, sessionObserver = sessionObserver)
        receiver.receive(like, "Firebase", sentAtMillis = null)
        runCurrent()
        sessionObserver.onSessionDeleted(ALICE, wasLastSession = false)
        feed.answer.complete(activity(anEntry("like:P1:2026-10-30", "like")))
        runCurrent()
        assertThat(posted()).isEmpty()
    }

    @Test
    fun `a push for an account that is gone reads nothing of its push store`() = runTest {
        val allowed = FakeSpiralNotificationsAllowed()
        aReceiver(sessions = listOf(BOB), notificationsAllowed = allowed).receive(push("approval", "a1"), "Firebase", sentAtMillis = null)
        aReceiver(notificationsAllowed = allowed).receive(push("approval", "b1", cs = "bob-cs"), "Firebase", sentAtMillis = null)
        assertThat(allowed.asked).containsExactly(SessionId(BOB))
        assertThat(posted().map { it.tag }).containsExactly("spiral|$BOB|approval|b1")
    }
}
