/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.posts

/**
 * How many posts may run at once on this phone (W9 § 8.7, AD28): by its memory, as I1 and I1b measured a post's renderer (45–66 MB) and
 * `:posts` itself (~105 MB). A low-RAM phone runs one; the others show their card or picture with «Tap to open».
 */
object SpiralPostLive {
    private const val GB = 1L shl 30

    // `totalMem` is below the advertised size (a "6 GB" phone reports about 5.5): it is held to nine tenths of each threshold
    private const val TOTAL_SHARE = 0.9

    /**
     * @param isLowRam `ActivityManager.isLowRamDevice`.
     * @param advertisedBytes `MemoryInfo.advertisedMem` (API 34+), if known.
     * @param totalBytes `MemoryInfo.totalMem`.
     */
    fun maxLive(isLowRam: Boolean, advertisedBytes: Long?, totalBytes: Long): Int {
        if (isLowRam) return 1
        val share = if (advertisedBytes != null && advertisedBytes > 0) 1.0 else TOTAL_SHARE
        val bytes = advertisedBytes?.takeIf { it > 0 } ?: totalBytes
        fun atLeast(gigabytes: Long) = bytes >= gigabytes * GB * share
        return when {
            atLeast(8) -> 6
            atLeast(6) -> 4
            atLeast(4) -> 2
            else -> 1
        }
    }
}

/** How long a post that failed to start waits before it is tried again (W9 § 4.2): 2, 4, 8, 16, 32, then 60 s. */
object SpiralPostBackoff {
    private const val LONGEST_MILLIS = 60_000L
    private const val MAX_SHIFT = 6

    /** After the [failures]-th failure in a row; none before the first. */
    fun delayMillis(failures: Int): Long {
        if (failures <= 0) return 0
        return minOf(LONGEST_MILLIS, 1_000L shl minOf(failures, MAX_SHIFT))
    }
}

/**
 * Who gives way when every slot runs a post (W9 § 4.5.4, iOS `makeRoom`): the least-seen live app, ties to the one wanted longest ago, so
 * a post the reader just left still finds its app on the way back. An app nobody sees gives way to any newcomer in sight; one the reader
 * sees only to a newcomer seen at least [MARGIN] more, so two rows both in sight don't swap their apps back and forth.
 */
object SpiralPostRoom {
    const val MARGIN = 0.2

    // Fractions come from pixel heights: a hair under the margin is the margin
    private const val EPSILON = 1e-9

    /**
     * @param K what names a holder.
     * @property key the holder.
     * @property seen the fraction of its row in sight, 0 for an app with no row in sight.
     * @property wantedAt when a row last asked for it, on any monotonic clock.
     */
    data class Holder<K>(val key: K, val seen: Double, val wantedAt: Long)

    /**
     * The app that gives way to a newcomer seen [newcomerSeen], or none: the newcomer keeps its card. [isTapToOpen]: the reader asked for
     * this one (W9 § 8.7), so the least seen gives way whatever the margin.
     */
    fun <K> victim(holders: List<Holder<K>>, newcomerSeen: Double, isTapToOpen: Boolean = false): K? {
        val coldest = holders.minWithOrNull(compareBy<Holder<K>> { it.seen }.thenBy { it.wantedAt }) ?: return null
        val isWorthIt = when {
            isTapToOpen -> true
            coldest.seen <= 0.0 -> newcomerSeen > 0.0
            else -> coldest.seen + MARGIN <= newcomerSeen + EPSILON
        }
        return coldest.key.takeIf { isWorthIt }
    }
}

/** What counts as seen (W9 § 4.4): the share of a row's height inside the window; being attached to a window is not being seen. */
object SpiralPostVisibility {
    /**
     * @param visibleHeight the row's height left after its bounds are clipped by every parent and the window.
     * @param height the row's own height.
     * @param isShown the row, and everything it sits in, is shown.
     */
    fun fraction(visibleHeight: Int, height: Int, isShown: Boolean): Double {
        if (!isShown || height <= 0) return 0.0
        return (visibleHeight.toDouble() / height).coerceIn(0.0, 1.0)
    }
}

/** Stand-in pictures (W9 § 4.7): only of a row at least half in sight, at most 2 pixels per dp, never a blank one. */
object SpiralPostPicture {
    const val REDUCED_SIDE = 16
    private const val MAX_SPAN = 8
    private const val MIN_SEEN = 0.5
    private const val MAX_PIXELS_PER_DP = 2f

    /** [argb]: the picture reduced to 16×16 pixels (256 ARGB ints). Blank when every channel, alpha too, spans at most 8. */
    fun isBlank(argb: IntArray): Boolean {
        for (shift in intArrayOf(24, 16, 8, 0)) {
            var low = Int.MAX_VALUE
            var high = Int.MIN_VALUE
            for (pixel in argb) {
                val channel = pixel ushr shift and 0xFF
                if (channel < low) low = channel
                if (channel > high) high = channel
            }
            if (argb.isNotEmpty() && high - low > MAX_SPAN) return false
        }
        return true
    }

    fun mayTake(seen: Double): Boolean = seen >= MIN_SEEN

    /** The factor a picture taken at [density] pixels per dp is scaled by. */
    fun scale(density: Float): Float = if (density <= MAX_PIXELS_PER_DP) 1f else MAX_PIXELS_PER_DP / density
}
