/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.posts

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId

/** An interactive post's action: one step of its shared state (W9 § 1.2). */
const val SPIRAL_ACTION_EVENT_TYPE = "com.spiral.app.action"

/**
 * Interactive posts' shared state, as the SDK's fold reads it (W9 § 6, § 7): the same rules on every phone. Pure and without I/O; every
 * call runs off the main thread. A failure is the SDK's own error, never "no action": `null` inside a success is the answer.
 */
interface SpiralAppPosts {
    /** A reader of the post [postEventId] that knows nothing yet, for [ownUserId]. Close it, off the main thread, when the post leaves. */
    suspend fun newPostReader(postEventId: EventId, ownUserId: UserId): SpiralAppPostReader

    /** [rawEvent] as every reader reads it, if it is an action of [postEventId] (W9 § 6.1). */
    suspend fun parseAction(rawEvent: String, postEventId: EventId): Result<SpiralParsedAction?>

    /**
     * The push of [rawEvent] for [receiverId] (W9 § 4.9): only an action of the post it names whose mentions name the receiver; its line
     * for [language], a line written for `""` first.
     */
    suspend fun actionNotification(rawEvent: String, receiverId: UserId, language: String): Result<SpiralAppActionNotification?>

    /** The redaction [rawEvent] is, if it is a redacted action or a redacted `m.room.encrypted`: for every post of the room. */
    suspend fun redaction(rawEvent: String): Result<SpiralRedaction?>

    /** The post an action names: where the room's feed routes it. */
    suspend fun actionPostId(rawEvent: String): Result<String?>

    /**
     * The `content` of an action of [postEventId] to send as [SPIRAL_ACTION_EVENT_TYPE]: [opJson] numbered [seq], the app's [summaryJson]
     * with its line cut as every reader cuts it, and [mentions] past what a reader counts left out. Fails with a
     * [SpiralWriteRefusedException] ([SpiralWriteRefusal.NotASummary], [SpiralWriteRefusal.ActionTooLarge], ...).
     */
    suspend fun buildAction(postEventId: EventId, opJson: String, seq: Long, summaryJson: String?, mentions: List<String>): Result<String>

    /**
     * Whether a reader opens a post's artifact whose packed container is [byteCount] bytes (W9 § 2): the bytes its digest is of, as a
     * publisher packs it before the upload and as a reader holds it after the download. A publisher refuses before the upload what this
     * refuses.
     */
    fun artifactOpens(byteCount: Long): Boolean

    /** How fast a post may write: ten at once, then one per 300 ms (the crate's preset, W9 vectors `bucket`). One per post session. */
    fun postWriteBucket(): SpiralTokenBucket

    /** The reader's touches on one app instance and its haptics, by the crate's rules (P6). One per app instance. */
    fun newPostTouches(): SpiralPostTouches

    /**
     * How long a post's write may take to send, in seconds from the host's start on it (Rust's `WRITE_SEND_BOUND`, `spiralWriteSendBoundS`,
     * SDK spiral.26): the app's own waits on a write are read from here, never written down.
     */
    fun writeSendBoundSeconds(): Double
}

/**
 * Whether the reader asked (P6, the SDK's `SpiralPostTouches`): the touches the host saw on one post's own view, and the post's haptics.
 * The host records; every rule is the crate's: a touch counts for 5 s, inclusive; one expand per touch, none for a touch at or before the
 * last expand or the viewer's close; haptics ten at once, then one per 100 ms. Times are seconds of a monotonic clock, one clock
 * throughout; a clock that went back fails closed. Thread-safe.
 */
interface SpiralPostTouches {
    /** The reader touched the post at [atSeconds]. */
    fun record(atSeconds: Double)

    /** The touch turned out to scroll the list, not the post. */
    fun revoke()

    /** The viewer closed at [atSeconds]: nothing touched at or before then opens the screen again. */
    fun viewerClosed(atSeconds: Double)

    /** Whether the reader touched the post in the 5 s up to and including [atSeconds]: a write's `touched`. */
    fun isRecent(atSeconds: Double): Boolean

    /** Takes the screen (`ui.expand`) once for a recent touch newer than the last expand and the viewer's close. */
    fun consumeForExpand(atSeconds: Double): Boolean

    /** A buzz (`ui.haptic`) at [atSeconds], within the crate's haptics bucket; no touch needed. */
    fun allowsHaptic(atSeconds: Double): Boolean
}

/** So many at once, then one per interval: the crate's rule (`SpiralTokenBucket`), asked before each write or buzz. Thread-safe. */
fun interface SpiralTokenBucket {
    /**
     * Takes a token if there is one, at [atSeconds] of a monotonic clock (the app's uptime, never the wall clock). None at a time that is
     * negative or not a number, and a clock that went back earns nothing for coming forward again.
     */
    fun take(atSeconds: Double): Boolean
}

/** One post's reader (W9 § 6.9 without I/O). Thread-safe. */
interface SpiralAppPostReader : AutoCloseable {
    /**
     * Raw decrypted events, any order, any number of times: the relations read and the live feed. Whether anything changed, the post
     * becoming cut ([SpiralAppPostSnapshot.isTruncated]) included.
     */
    suspend fun absorb(rawEvents: List<String>): Result<Boolean>

    /** The post as everything absorbed folds it; [language] picks the summary's line. */
    suspend fun snapshot(language: String): Result<SpiralAppPostSnapshot>

    /**
     * Whom a write by this user pushes, and its summary as it goes out (P6, W9 § 3.3 step 7, § 3.5, D16): the SDK's whole answer, with no
     * rule of the app's added. [summaryJson] is the post's suggestion as it wrote it; [touched] whether the reader touched the post just
     * now ([SpiralPostTouches.isRecent]); [joined] the room's joined people as the app counts them; [pending] this user's writes still on
     * the way, oldest first, with what each claimed. Fails with a [SpiralWriteRefusedException] ([SpiralWriteRefusal.NotASummary]).
     */
    suspend fun writeSummary(summaryJson: String?, touched: Boolean, joined: List<String>, pending: List<SpiralPendingWrite>): Result<SpiralWriteSummary>

    /**
     * Checks a write by this user against everything absorbed and its own writes still on the way ([pending], oldest first, each with
     * the `seq` it was sent with); it is numbered after the highest `seq` known or pending. Whether the post may be written on at all (a
     * read succeeded) is the caller's to ask first. Fails with a [SpiralWriteRefusedException].
     */
    suspend fun prepareWrite(opJson: String, pending: List<SpiralPendingWrite>): Result<SpiralPreparedWrite>

    /**
     * The folded state with this user's writes still on the way ([pending], oldest first) applied, as the fold will apply them: one whose
     * `seq` a known action already spent is not (it will land after it and be dropped); one on a redacted action's `seq` is, as a
     * redacted action spends nothing. Which of [pending] still count is the fold's to say, not the caller's.
     */
    suspend fun echoState(pending: List<SpiralPendingWrite>): Result<String>

    /**
     * What becomes of this user's [write] now that its own event [eventId] is back, live or through a relations read: the SDK's whole
     * answer (W9 `own_write`), with nothing of the app's added. Asked once per event id, after the event was absorbed; [pending] is the
     * user's other writes still on the way, oldest first, without this one. Fails with a [SpiralWriteRefusedException] only for a write
     * that isn't an operation.
     */
    suspend fun settleOwnWrite(eventId: String, write: SpiralPendingWrite, pending: List<SpiralPendingWrite>): Result<SpiralWriteOutcome>

    /**
     * What becomes of this user's [write] if its own event is back, found by the transaction id it was sent under (the SDK's
     * `settle_returned_write`, spiral.26; one stage since spiral.28: «returned → counts»): from the live feed or a relations read alike. None while
     * no event of it is absorbed: keep the write as it is. Asked, after absorbing, for every write whose event id the app doesn't know; the
     * write is known by [SpiralReturnedWrite.eventId] from then on and is not sent again. [pending] is the user's other writes still on the
     * way, oldest first, without this one. Fails with a [SpiralWriteRefusedException] only for a write that isn't an operation.
     */
    suspend fun settleReturnedWrite(write: SpiralPendingWrite, pending: List<SpiralPendingWrite>): Result<SpiralReturnedWrite?>

    /**
     * When to read the post's relations: what happened, [event], at [nowSeconds] of a monotonic clock (one clock throughout), and what to
     * do now. Each answer replaces the one before; the rules and the numbers are the SDK's (`ReadSchedule`), never the app's.
     */
    suspend fun nextRead(nowSeconds: Double, event: SpiralReadEvent): Result<SpiralReadAction>

    /** What a card may say of the reads so far. */
    suspend fun readVerdict(): Result<SpiralReadVerdict>
}

/** What happened, for [SpiralAppPostReader.nextRead]; the reader's own facts (numbers missing, the known count) the SDK reads itself. */
enum class SpiralReadEvent {
    /** Someone sees the post: its card, the full-screen viewer, or the person writing to it. */
    Shown,

    /** Nobody sees it any more: no card, no viewer, no composer. */
    Hidden,

    /** The feed asks for a refresh: the app came back to the front, the post came back into view after its read went stale. */
    RefreshRequested,

    /** Live events of the post were absorbed. */
    LiveAbsorbed,

    /** The person asked: the post opened full screen, a write was refused because the post isn't read, or Retry. */
    PersonAsked,

    /** The read [SpiralReadAction.ReadNow] asked for succeeded, and what it brought is absorbed. */
    ReadSucceeded,

    /** The read [SpiralReadAction.ReadNow] asked for failed. */
    ReadFailed,

    /** The time [SpiralReadAction.WakeAt] named has come. */
    Due,
}

/** What to do now; each answer replaces the one before, so a post keeps at most one timer. */
sealed interface SpiralReadAction {
    /** Cancel the timer and read the relations once, now. */
    data object ReadNow : SpiralReadAction

    /** At [atSeconds] of the same clock, tell [SpiralReadEvent.Due]. */
    data class WakeAt(val atSeconds: Double) : SpiralReadAction

    /** No timer; a read in flight goes on. */
    data object Idle : SpiralReadAction
}

/** What a card may say of the reads. */
enum class SpiralReadVerdict {
    /** No read has ended yet. */
    NotRead,

    /** Every read so far failed. */
    Failed,

    /** A read succeeded: the snapshot stands. */
    Read,
}

/** What becomes of this user's write once its own event is back (W9 `own_write`). */
sealed interface SpiralWriteOutcome {
    /** It was the first at its `seq`: it counts. */
    data object Landed : SpiralWriteOutcome

    /**
     * It lost its `seq` and means the same on the new state. Nothing is shown.
     *
     * @property write takes its place among the writes on the way; its [SpiralPendingWrite.transactionId] is the one every try of the
     *   resend goes under, derived from the lost event, so a try whose answer was lost is one event at the server.
     * @property echoStateJson the state with every write on the way and this one applied.
     * @property contentJson sent as `com.spiral.app.action` exactly as it is.
     * @property redactEventId the lost event, redacted before the resend.
     */
    data class Resend(
        val write: SpiralPendingWrite,
        val echoStateJson: String,
        val contentJson: String,
        val redactEventId: String,
    ) : SpiralWriteOutcome {
        // The content and the state are what people wrote: kept out of logs
        override fun toString(): String = "Resend(seq=${write.seq}, redact=$redactEventId)"
    }

    /** It lost its `seq` (or the post cut it) and is not sent again: the person is told their move didn't count; [redactEventId] goes. */
    data class Refused(val reason: SpiralResendRefusal, val redactEventId: String) : SpiralWriteOutcome

    /** It lost its `seq` and later writes of this user override all of it: dropped, nothing shown; [redactEventId] goes. */
    data class Superseded(val redactEventId: String) : SpiralWriteOutcome

    /**
     * An earlier event of the same write, under its transaction id and `seq`, came first: a try sent again after the server had forgotten
     * the id made this second one. The write counts through the first, or is settled with it; this copy is no move: nothing is shown,
     * and [redactEventId] goes, quietly.
     */
    data class Duplicate(val redactEventId: String) : SpiralWriteOutcome

    /** No action by its id is held, and none was cut: it was redacted, or isn't absorbed yet. It leaves; nothing else happens. */
    data object Gone : SpiralWriteOutcome
}

/**
 * A write of this user's whose event is back, found by its transaction id.
 *
 * @property eventId its event, the first in room order under its transaction id: the write is known by it from now on.
 * @property outcome what becomes of the write, done as [SpiralAppPostReader.settleOwnWrite]'s answer is.
 */
data class SpiralReturnedWrite(val eventId: String, val outcome: SpiralWriteOutcome)

/** Why a lost write is not sent again: one notice for all of them; the reason is for logs. */
enum class SpiralResendRefusal {
    AlreadyResent,
    WouldOverwrite,
    NotOwner,
    TooManyActions,
    StateTooLarge,
    SequenceExhausted,
    ActionTooLarge,
}

/**
 * A write of this user's still on the way: sent, not yet read back.
 *
 * @property opJson the operation, compact JSON.
 * @property seq the `seq` it was sent with.
 * @property transactionId the transaction id every try of it is sent under: [SpiralPreparedWrite.transactionId] for a write the person
 *   made, the SDK's own for a resend. Kept as long as the write; [SpiralAppPostReader.settleReturnedWrite] finds the write's event by it.
 * @property isResend it is a lost write sent again ([SpiralWriteOutcome.Resend]): if it loses too, it isn't sent a third time. False for
 *   a write the person made.
 * @property mentions whom its action mentions ([SpiralWriteSummary.mentions]); a resend keeps the lost write's.
 * @property answers the moves it answers ([SpiralWriteSummary.answers]); a resend keeps the lost write's.
 */
data class SpiralPendingWrite(
    val opJson: String,
    val seq: Long,
    val transactionId: String,
    val isResend: Boolean = false,
    val mentions: List<String> = emptyList(),
    val answers: List<String> = emptyList(),
) {
    // The operation is what people wrote: kept out of logs
    override fun toString(): String = "SpiralPendingWrite(seq=$seq, isResend=$isResend)"
}

/**
 * A write's summary as it goes out, and whom it pushes (P6).
 *
 * @property summaryJson the summary to build the action with, compact JSON with sorted keys; none without one.
 * @property mentions whom the action mentions: passed to [SpiralAppPosts.buildAction] and kept on the write's [SpiralPendingWrite].
 * @property answers the moves the write answers that no write on the way answers yet: kept on the write's [SpiralPendingWrite].
 */
data class SpiralWriteSummary(val summaryJson: String?, val mentions: List<String>, val answers: List<String>) {
    // The summary is what a post wrote: kept out of logs
    override fun toString(): String = "SpiralWriteSummary(mentions=${mentions.size}, answers=${answers.size})"
}

/**
 * A write that may go out.
 *
 * @property echoStateJson the state with everything pending and this write applied: shown at once, before the round trip.
 * @property seq the `seq` the action carries.
 * @property transactionId the transaction id to send the action under, the first try and every retry of this app's own: a send whose
 *   answer was lost is then one event at the server.
 */
data class SpiralPreparedWrite(val echoStateJson: String, val seq: Long, val transactionId: String) {
    // The state is what people wrote: kept out of logs
    override fun toString(): String = "SpiralPreparedWrite(seq=$seq)"
}

/** Why the fold refuses a write: every reader would read it differently, or not at all. */
enum class SpiralWriteRefusal {
    /** The operation can't be read, or holds a number other than an integer within ±(2^53 − 1). */
    NotAnOperation,

    /** It writes into another user's namespace. */
    NotOwner,

    /** Every reader's fold would stop at the budget before all of it was applied. */
    StateTooLarge,

    /** The post holds as many actions as a reader keeps, or was cut. */
    TooManyActions,

    /** The post has used every `seq`. */
    SequenceExhausted,

    /** The summary isn't a JSON object, nests deeper than a value may, or breaks the number rule. */
    NotASummary,

    /** The action is past the bound every reader holds it to. */
    ActionTooLarge,
}

class SpiralWriteRefusedException(
    val refusal: SpiralWriteRefusal,
    cause: Throwable? = null,
) : Exception("The fold refused a write: $refusal", cause)

/**
 * @property stateJson the folded state, compact JSON.
 * @property highestSeq the highest `seq` known, 0 if none.
 * @property missingSeqs the first 64 numbers missing that no redaction explains; empty when nothing is missing.
 * @property isReady nothing missing, cut or over the budget. False with no [missingSeqs]: partial, and vouched.
 * @property knownCount actions kept, at most 2,000.
 * @property redactedCount redacted actions counted, at most 2,000: for showing and logging only, what they explain is in [missingSeqs].
 * @property isTruncated more actions than are kept: partial for good.
 * @property wantsReading a redaction made room for an action that wasn't kept: read the relations again.
 * @property isOverBudget the fold stopped at the budget.
 * @property skipped actions whose operation couldn't be read, by event id, in room order.
 * @property refused actions that wrote into somebody else's namespace, by event id.
 * @property awaitingReply people pinged who have done nothing in the post since.
 * @property newestTs the newest `origin_server_ts` known, 0 if none.
 * @property summary the newest action's summary; none if that one has none.
 */
data class SpiralAppPostSnapshot(
    val stateJson: String,
    val highestSeq: Long,
    val missingSeqs: List<Long>,
    val isReady: Boolean,
    val knownCount: Int,
    val redactedCount: Int,
    val isTruncated: Boolean,
    val wantsReading: Boolean,
    val isOverBudget: Boolean,
    val skipped: List<String>,
    val refused: List<String>,
    val awaitingReply: List<String>,
    val newestTs: Long,
    val summary: SpiralAppPostSummary?,
) {
    // The state and the line are what people wrote: kept out of logs
    override fun toString(): String = "SpiralAppPostSnapshot(highestSeq=$highestSeq, missing=${missingSeqs.size}, isReady=$isReady, known=$knownCount)"
}

/**
 * @property line for the reader's language, cleaned and cut; none if blank.
 * @property countdownToMs Unix milliseconds the card counts down to.
 * @property notify `none`, `badge` or `ping`, as the post suggests it.
 * @property notifyUsers whom the post suggests to notify.
 * @property notifyKind `turn`, `challenge`, `record`, `result` or `mention`.
 * @property writer who wrote the action the summary is of.
 */
data class SpiralAppPostSummary(
    val line: String?,
    val countdownToMs: Long?,
    val notify: String?,
    val notifyUsers: List<String>,
    val notifyKind: String?,
    val writer: String,
) {
    override fun toString(): String = "SpiralAppPostSummary(hasLine=${line != null}, countdownToMs=$countdownToMs)"
}

/**
 * @property eventId the action's event.
 * @property sender who sent it.
 * @property originServerTs its `origin_server_ts`, in milliseconds.
 * @property seq in 1..100,000.
 * @property opJson its operation; none if it can't be read (the action still counts).
 * @property hasState it carries a state within the bounds.
 * @property mentions whom it mentions: at most 50.
 * @property transactionId the transaction id it was sent under (`unsigned.transaction_id`): only on this device's own events, as the
 *   server shows it to the device that sent it.
 */
data class SpiralParsedAction(
    val eventId: String,
    val sender: String,
    val originServerTs: Long,
    val seq: Long,
    val opJson: String?,
    val hasState: Boolean,
    val mentions: List<String>,
    val transactionId: String?,
) {
    override fun toString(): String = "SpiralParsedAction($eventId, seq=$seq)"
}

/**
 * @property eventId the redacted event.
 * @property isAction still typed as an action, so every post counts it; else a redacted `m.room.encrypted`.
 */
data class SpiralRedaction(val eventId: String, val isAction: Boolean)

/**
 * @property kind why it pings.
 * @property line the summary's line in the receiver's language; none if blank.
 * @property postEventId the post a tap opens.
 */
data class SpiralAppActionNotification(
    val kind: SpiralNotifyKind,
    val line: String?,
    val postEventId: String,
) {
    override fun toString(): String = "SpiralAppActionNotification($kind)"
}

enum class SpiralNotifyKind {
    Turn,
    Challenge,
    Record,
    Result,
    Mention,
}
