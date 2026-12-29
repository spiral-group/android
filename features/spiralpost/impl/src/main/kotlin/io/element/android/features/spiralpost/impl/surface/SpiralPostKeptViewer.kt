/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.activity.ComponentActivity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * The picture of a post open full screen as its screen went with the viewer still open (an activity recreation: text size, language),
 * for the screen made anew to show in its viewer until the post draws again. A screen's live posts don't outlive it, so this is the one
 * thing of them that does: one picture, in memory only (W9 § 4.7), taken once, and dropped after [KEEP_MILLIS] if no screen asked for it.
 * A process that died keeps no picture, so a viewer reopened then shows the post's ground until it draws.
 *
 * Which post's viewer is open is the screen's saved state. A process started again makes the room's screen anew, without it (Element's
 * room flow loads its room again first), so the activity's saved state keeps it too ([attach]): the account, the room and the post, with
 * when it was saved. It is taken back once, by the first timeline of that room within [RESTORED_MILLIS] of the process starting, and only
 * when the person started the app again themselves (the launcher, the recent apps): a notification or a link opens the room they asked
 * for, never a full-screen post over it. A viewer left more than [SAVED_MAX_AGE_MILLIS] before opens nothing.
 */
@SingleIn(AppScope::class)
@Inject
class SpiralPostKeptViewer(@AppCoroutineScope private val scope: CoroutineScope) {
    private class Kept(val sessionId: SessionId, val eventId: EventId, val picture: Any)

    private var kept: Kept? = null
    private var expiry: Job? = null

    /** [eventId]'s viewer in [sessionId] went with its screen, showing [picture]. Main thread. */
    fun keep(sessionId: SessionId, eventId: EventId, picture: Any) {
        val value = Kept(sessionId, eventId, picture)
        kept = value
        expiry?.cancel()
        expiry = scope.launch {
            delay(KEEP_MILLIS)
            if (kept === value) kept = null
        }
    }

    /** The picture kept for [eventId]'s viewer in [sessionId], if it is the one kept; whatever was kept goes. Main thread. */
    fun take(sessionId: SessionId, eventId: EventId): Any? {
        val value = kept
        kept = null
        expiry?.cancel()
        expiry = null
        return value?.takeIf { it.sessionId == sessionId && it.eventId == eventId }?.picture
    }

    private class Open(val owner: WeakReference<Any>, val sessionId: SessionId, val roomId: RoomId, val eventId: EventId)

    private class Restored(val sessionId: SessionId, val roomId: RoomId, val eventId: EventId)

    private var open: Open? = null
    private var restored: Restored? = null
    private var restoredExpiry: Job? = null

    /** The wall clock the saved viewer's age is read on; the tests set their own. */
    internal var wallClock: () -> Long = System::currentTimeMillis

    /** How long ago this process started; the tests set their own. */
    internal var processAgeMillis: () -> Long = { SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() }

    /**
     * [owner]'s viewer in [roomId] of [sessionId] shows [eventId] now, or nothing; another owner's nothing leaves the one open. The owner
     * (a timeline) is held weakly: one that went without saying so keeps nothing open. Main thread.
     */
    fun report(owner: Any, sessionId: SessionId, roomId: RoomId, eventId: EventId?) {
        val current = open?.takeIf { it.owner.get() != null }
        open = when {
            eventId != null -> Open(WeakReference(owner), sessionId, roomId, eventId)
            current?.owner?.get() === owner -> null
            else -> current
        }
    }

    /** What the activity keeps of the viewer open: its account, room and post, and when. */
    internal fun savedState(): String? = open?.takeIf { it.owner.get() != null }?.let {
        listOf(it.sessionId.value, it.roomId.value, it.eventId.value, wallClock().toString()).joinToString(SEPARATOR)
    }

    /**
     * The activity's kept [value], in a process the person started again ([isPersonsRestart]); the same process has the screen's own, and a
     * notification or a link opens what it names. Main thread.
     */
    internal fun restore(value: String?, isPersonsRestart: Boolean) {
        val parts = value?.split(SEPARATOR)?.takeIf { isPersonsRestart && it.size == 4 } ?: return
        val age = parts[3].toLongOrNull()?.let { wallClock() - it } ?: return
        if (age !in 0..SAVED_MAX_AGE_MILLIS) return
        val kept = runCatchingExceptions { Restored(SessionId(parts[0]), RoomId(parts[1]), EventId(parts[2])) }.getOrNull() ?: return
        restored = kept
        restoredExpiry?.cancel()
        restoredExpiry = scope.launch {
            delay(RESTORED_MILLIS)
            if (restored === kept) restored = null
        }
    }

    /** The post whose viewer the process before had open, if it was in [roomId] of [sessionId]; whatever was restored goes. Main thread. */
    fun takeRestored(sessionId: SessionId, roomId: RoomId): EventId? {
        val value = restored
        restored = null
        restoredExpiry?.cancel()
        restoredExpiry = null
        return value?.takeIf { it.sessionId == sessionId && it.roomId == roomId }?.eventId
    }

    /** Keeps the viewer open in [activity]'s saved state, and takes back what a process before kept there. Once per activity. */
    fun attach(activity: ComponentActivity) {
        val registry = activity.savedStateRegistry
        if (registry.getSavedStateProvider(SAVED_KEY) != null) return
        registry.registerSavedStateProvider(SAVED_KEY) { Bundle().apply { putString(SAVED_KEY, savedState()) } }
        // Element hands an intent that comes before the first screen to the activity (`setIntent`): a notification's is a view, not a launch
        val isPersonsLaunch = activity.intent?.action == Intent.ACTION_MAIN
        val isNewProcess = processAgeMillis() < RESTORED_MILLIS
        restore(registry.consumeRestoredStateForKey(SAVED_KEY)?.getString(SAVED_KEY), isPersonsRestart = isNewProcess && isPersonsLaunch)
    }

    /**
     * Which post's viewer a screen made anew in [roomId] of [sessionId] opens again: its own [saved] state first, else what the activity
     * kept through a process started again, which then goes either way.
     */
    fun restoredFor(activity: ComponentActivity?, sessionId: SessionId, roomId: RoomId, saved: String?): String? {
        val fromActivity = activity?.let {
            attach(it)
            takeRestored(sessionId, roomId)
        }
        return saved ?: fromActivity?.value
    }

    companion object {
        /** A recreation makes the new screen within a second of the old one going: anything older was kept for nobody. */
        const val KEEP_MILLIS = 10_000L

        /** A process started again shows the room it was on within seconds: past this the person is elsewhere, and nothing reopens. */
        const val RESTORED_MILLIS = 30_000L

        /**
         * A viewer is a moment's look at a post. Back within a few minutes the person is still in it; later, Android has shown the room
         * where they left it, and a post over it would be a surprise: the row is there to open it again.
         */
        const val SAVED_MAX_AGE_MILLIS = 5 * 60_000L

        private const val SAVED_KEY = "spiral_post_viewer"
        private const val SEPARATOR = "\n"
    }
}
