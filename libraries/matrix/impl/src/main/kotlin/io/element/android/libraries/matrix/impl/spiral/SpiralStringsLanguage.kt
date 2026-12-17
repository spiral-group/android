/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.spiral.strings.SpiralLanguage
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import java.util.concurrent.atomic.AtomicReference

/**
 * The language Spiral's strings are read in ([SpiralLanguage]), for a line the SDK words for its reader: a post's move in the room list.
 * A line is worded when its room's summary is made (the SDK's call is per room and suspends, too much for drawing a row); [changes] says
 * when the reader switched language, so the summaries are made again in it.
 */
fun interface SpiralStringsLanguage {
    fun current(): String

    /** Each language the reader switches to, once; none by default. */
    val changes: Flow<String> get() = emptyFlow()
}

/** Read once per locale list ([SpiralLanguageCache]); a configuration change that brings a new language is told on [changes]. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidSpiralStringsLanguage(
    @ApplicationContext private val context: Context,
) : SpiralStringsLanguage {
    private val cache = SpiralLanguageCache(
        locales = { context.resources.configuration.locales.toLanguageTags() },
        read = { SpiralLanguage.of(context) },
    )

    init {
        context.registerComponentCallbacks(
            object : ComponentCallbacks {
                override fun onConfigurationChanged(newConfig: Configuration) = cache.recheck()

                @Deprecated("Deprecated in Java")
                override fun onLowMemory() = Unit
            }
        )
    }

    override val changes: Flow<String> = cache.changes

    override fun current(): String = cache.current()
}

/**
 * The language read once per locale list: finding it builds a configuration context, too much for every row of the room list. [recheck]
 * after a configuration change tells a new language on [changes], once.
 */
internal class SpiralLanguageCache(
    private val locales: () -> String,
    private val read: () -> String,
) {
    private val last = AtomicReference<Pair<String, String>?>(null)
    private val switched = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val changes: Flow<String> = switched

    fun current(): String {
        val now = locales()
        last.get()?.let { (forLocales, language) -> if (forLocales == now) return language }
        return read().also { last.set(now to it) }
    }

    fun recheck() {
        val before = last.get()?.second
        val now = current()
        if (before != null && before != now) switched.tryEmit(now)
    }
}
