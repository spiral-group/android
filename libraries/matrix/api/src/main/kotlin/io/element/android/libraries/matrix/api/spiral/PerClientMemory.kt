/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.job
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * What Spiral's session work keeps for each Matrix client, for as long as that client lives. A subclass is app-scoped
 * (`@SingleIn(AppScope::class)`).
 *
 * The session graph, and every session-scoped object in it, is made anew with every session node, so with every activity the system
 * recreates while the process lives (a font or language change, for one). The Matrix client outlives those graphs: what was done for it,
 * kept here, isn't done again by the next graph's object. A new client, a new sign-in or a new launch, starts with nothing here, so the work
 * is still done once for it.
 *
 * Keyed by the client instance, weakly, so a value goes with its client. A value must hold neither the client nor anything of a session
 * graph, or neither would ever go.
 */
open class PerClientMemory<T : Any>(private val create: () -> T) {
    private val clients = WeakHashMap<MatrixClient, T>()

    @Synchronized
    fun of(client: MatrixClient): T = clients.getOrPut(client, create)
}

/**
 * A session-scoped object made once per Matrix client rather than once per session graph (see [PerClientMemory]): the first graph over a
 * client makes it, with that graph's dependencies, and the graphs made anew over the same client get the same one. A subclass is app-scoped.
 *
 * Unlike a [PerClientMemory] value, the object may hold the client, and what the first graph gave it, as long as none of that holds an
 * activity: it is let go when the client's session scope ends (a sign-out, a deletion, the client destroyed), and weakly with the client.
 *
 * The graphs still made over a client whose scope has ended (in the moments of a sign-out) share one object too, made anew for them:
 * held only as long as one of them holds it, since an object that holds its client would otherwise keep the client's key forever.
 */
open class PerClientObject<T : Any> {
    private val clients = WeakHashMap<MatrixClient, T>()
    private val ended = WeakHashMap<MatrixClient, WeakReference<T>>()

    /** The [client]'s object while one is held, made by nobody here: for work outside a session graph. */
    fun held(client: MatrixClient): T? = synchronized(this) { clients[client] }

    fun of(client: MatrixClient, create: () -> T): T {
        val job = client.sessionCoroutineScope.coroutineContext.job
        val made = synchronized(this) {
            clients[client]?.let { return it }
            if (job.isCompleted) {
                // Not one made for each graph, nor one called for each beat of the same graph: theirs, while they live
                ended[client]?.get()?.let { return it }
                return create().also { ended[client] = WeakReference(it) }
            }
            create().also { clients[client] = it }
        }
        // Weakly: a client that is let go without being destroyed doesn't stay for this
        val ref = WeakReference(client)
        job.invokeOnCompletion {
            ref.get()?.let { gone -> synchronized(this) { if (clients[gone] === made) clients.remove(gone) } }
        }
        return made
    }
}
