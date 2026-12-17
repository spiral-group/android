/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.composer

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.model.FeedStanding
import io.element.android.libraries.feed.api.rules.FeedRules
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiralrules.feed.FeedText
import io.element.android.libraries.spiralrules.feed.FeedTextKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

/**
 * The composer (W12 § 6.4, § 12.3 [A]). One key per composer session, kept with the draft, so a retry and a draft restored after the app
 * was closed mid-post send the same post, never two. The draft is saved a second after typing pauses, at once when the page goes, and
 * before sending; a blank text deletes it. Post closes the page ([onClose]) and hands the post to the session: it shows on Latest at once.
 */
@AssistedInject
class FeedComposerPresenter(
    @Assisted private val onClose: () -> Unit,
    private val store: FeedStore,
    private val service: FeedService,
    private val sender: FeedPostSender,
    private val matrixClient: MatrixClient,
) : Presenter<FeedComposerState> {
    @AssistedFactory
    fun interface Factory {
        fun create(onClose: () -> Unit): FeedComposerPresenter
    }

    @Composable
    override fun present(): FeedComposerState {
        val coroutineScope = rememberCoroutineScope()
        val ownUser by matrixClient.userProfile.collectAsState()
        // What opens: the draft, unless its post is on its way (then a new post), or a refused one to edit (then its key until the text
        // changes). Read off the main thread; kept across rotation and process death with the text, so it is read once.
        var opening by rememberSaveable { mutableStateOf<Opening?>(null) }
        var text by rememberSaveable { mutableStateOf("") }
        var key by rememberSaveable { mutableStateOf("") }
        // The refused post this composer edits, as it opened: Discard, or the text cleared, puts it back
        var edited by rememberSaveable { mutableStateOf<EditedPost?>(null) }
        var isFinished by remember { mutableStateOf(false) }
        var standing by remember { mutableStateOf<FeedStanding?>(null) }
        var hasAcceptedRules by rememberSaveable { mutableStateOf(false) }
        var rules by remember { mutableStateOf<FeedRulesSheetState?>(null) }
        var dialog by remember { mutableStateOf<FeedComposerDialog?>(null) }
        var textVersion by remember { mutableIntStateOf(0) }

        LaunchedEffect(Unit) {
            if (opening != null) return@LaunchedEffect
            val read = openingDraft()
            text = read.text
            key = read.key
            edited = read.refusedKey?.let { EditedPost(it, read.text) }
            opening = read
        }
        LaunchedEffect(Unit) {
            // Nobody asked for it: the read window is waited out once. A failure leaves the notice out; the server still decides.
            standing = (service.standing() as? FeedResult.Success)?.value
        }
        val length = FeedText.length(text)

        fun isSending(of: String) = store.pendingPosts.value.any { it.key == of && it.delivery == FeedDelivery.Sending }

        // The post this composer edits went out meanwhile (its Retry on Latest): while it is on its way, and once the server has it, the key
        // is that post's, and this text goes under a new one, never a key the server has spent
        fun leaveTakenKey() {
            val isPublished = edited != null && store.pendingPosts.value.none { it.key == key }
            if (!isSending(key) && !isPublished) return
            key = newIdempotencyKey()
            edited = null
        }

        // The text as the draft and, when it can be posted, as the row of the refused post it edits (the SDK's rules say under which key):
        // the row on Latest shows what its Retry sends. Text too long to post is kept as typed and the row stays.
        fun saveDraft() {
            leaveTakenKey()
            if (FeedTextKind.Post.isPostable(FeedText.length(text))) key = store.revisePendingPost(key, text)
            sender.keepDraft(text, key)
        }

        // The edited refused post as it was, with its draft; otherwise no draft of this composer's
        fun discardDraft() {
            val post = edited
            if (post != null && store.restorePendingPost(post.key, post.text, from = key)) {
                key = post.key
                sender.keepDraft(post.text, post.key)
            } else {
                sender.deleteDraft(key)
            }
        }

        // Blank text is no draft, and an edit of a refused post cleared away puts the post back. A post on its way keeps its key and its
        // draft until its send ends: left alone.
        fun keepDraft() {
            if (isFinished || opening == null || isSending(key)) return
            if (FeedText.length(text) == 0) discardDraft() else saveDraft()
        }

        LaunchedEffect(textVersion) {
            if (textVersion == 0) return@LaunchedEffect
            delay(DRAFT_SAVE_DELAY)
            keepDraft()
        }

        fun close(keepingDraft: Boolean) {
            if (keepingDraft) {
                saveDraft()
            } else if (!isSending(key)) {
                discardDraft()
            }
            isFinished = true
            onClose()
        }

        // One path: the store sends the text under the key the SDK's rules give a refused row, its draft kept first
        fun send() {
            isFinished = true
            leaveTakenKey()
            if (FeedTextKind.Post.isPostable(length)) key = store.revisePendingPost(key, text)
            sender.send(text, key)
            onClose()
        }

        fun post() {
            val from = opening ?: return
            if (isFinished || !FeedTextKind.Post.isPostable(length)) return
            val current = standing
            // A post the server refused for the rules is not sent again before they are agreed to here, whatever the standing said.
            val needsRules = from.isRefusedForRules || current != null && !current.rulesAccepted
            if (needsRules && !hasAcceptedRules) {
                val serverVersion = if (from.isRefusedForRules) from.rulesVersion else current?.rulesVersion
                if (FeedRules.isOutdated(serverVersion)) {
                    dialog = FeedComposerDialog.UpdateRequired
                } else {
                    rules = FeedRulesSheetState(isAccepting = false, hasFailed = false)
                }
                return
            }
            send()
        }

        fun acceptRules() {
            if (rules?.isAccepting == true) return
            rules = FeedRulesSheetState(isAccepting = true, hasFailed = false)
            coroutineScope.launch {
                when (val result = service.acceptRules(FeedRules.VERSION)) {
                    is FeedResult.Success -> {
                        hasAcceptedRules = true
                        standing = result.value
                        rules = null
                        if (opening != null) send()
                    }
                    is FeedResult.Failure -> {
                        val error = result.error
                        if (error is FeedError.RulesNotAccepted) {
                            rules = null
                            // Only an update brings newer rules; older or unnamed ones are a pause on the server's side.
                            dialog = if (FeedRules.isOutdated(error.currentVersion)) FeedComposerDialog.UpdateRequired else FeedComposerDialog.RulesPaused
                        } else {
                            rules = FeedRulesSheetState(isAccepting = false, hasFailed = true)
                        }
                    }
                }
            }
        }

        fun handleEvent(event: FeedComposerEvent) {
            when (event) {
                is FeedComposerEvent.TextChanged -> {
                    text = event.text
                    textVersion++
                }
                FeedComposerEvent.Post -> post()
                FeedComposerEvent.Cancel -> if (text.isBlank()) close(keepingDraft = false) else dialog = FeedComposerDialog.ConfirmCancel
                FeedComposerEvent.SaveDraftAndClose -> close(keepingDraft = true)
                FeedComposerEvent.DiscardAndClose -> close(keepingDraft = false)
                FeedComposerEvent.DismissDialog -> dialog = null
                FeedComposerEvent.AgreeToRules -> acceptRules()
                FeedComposerEvent.DeclineRules -> if (rules?.isAccepting != true) rules = null
                FeedComposerEvent.Stopped -> keepDraft()
            }
        }

        return FeedComposerState(
            ownUser = ownUser,
            text = text,
            counter = FeedTextKind.Post.counter(length),
            isLoading = opening == null,
            canPost = opening != null && FeedTextKind.Post.isPostable(length) && !isFinished,
            isClosing = isFinished,
            notice = standing?.notice(),
            rules = rules,
            dialog = dialog,
            eventSink = ::handleEvent,
        )
    }

    private suspend fun openingDraft(): Opening {
        val draft = sender.readDraft()
        val pending = draft?.let { kept -> store.pendingPosts.value.firstOrNull { it.key == kept.idempotencyKey } }
        val refusal = pending?.error as? FeedError.RulesNotAccepted
        return when {
            draft == null -> Opening(text = "", key = newIdempotencyKey())
            // Its post is on its way: a new post, and that draft is left alone until the send ends.
            pending?.delivery == FeedDelivery.Sending -> Opening(text = "", key = newIdempotencyKey())
            pending?.delivery is FeedDelivery.Failed -> Opening(
                text = draft.text,
                key = draft.idempotencyKey,
                refusedKey = draft.idempotencyKey,
                isRefusedForRules = refusal != null,
                rulesVersion = refusal?.currentVersion,
            )
            else -> Opening(text = draft.text, key = draft.idempotencyKey)
        }
    }

    companion object {
        /** After typing pauses: a crash or a kill loses at most this. */
        val DRAFT_SAVE_DELAY = 1.seconds
    }
}

/** One per composer session, and a new one when the post it edits went out meanwhile. */
private fun newIdempotencyKey(): String = UUID.randomUUID().toString()

/**
 * What the composer opens with. [refusedKey]: the draft is a refused post's, shown on Latest with Retry; [isRefusedForRules]: refused
 * because the rules weren't agreed to, the server's version then [rulesVersion].
 */
@Parcelize
internal data class Opening(
    val text: String,
    val key: String,
    val refusedKey: String? = null,
    val isRefusedForRules: Boolean = false,
    val rulesVersion: String? = null,
) : Parcelable

/** The refused post a composer edits, as it opened. */
@Parcelize
internal data class EditedPost(val key: String, val text: String) : Parcelable

private fun FeedStanding.notice(): FeedComposerNotice? =
    suspendedUntil?.let { FeedComposerNotice.Suspended(it) }
        ?: postsPerDay?.takeIf { hasReachedDailyCap }?.let { FeedComposerNotice.DailyCap(it) }
