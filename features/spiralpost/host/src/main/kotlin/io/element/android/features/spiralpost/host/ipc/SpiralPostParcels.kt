/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.ipc

import android.os.IBinder
import android.os.Parcel
import android.os.Parcelable
import android.os.SharedMemory
import android.system.OsConstants
import android.view.SurfaceControlViewHost
import androidx.annotation.RequiresApi
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import kotlinx.parcelize.Parcelize

/**
 * What `:posts` says once, after its start (W9 § 8.2, I1b § 10.1): whether it may play posts at all.
 *
 * @property isLive the filter is on and every probe was refused, the WebView passes the gate and the dead proxy is applied.
 * @property why empty when live; else the first thing that failed, for the log.
 * @property webViewVersion the WebView package's version name, for the log.
 * @property isWebViewRefused the gate refused the WebView itself, so its update could help (W9 § 9: the card offers it); false when
 *   live, and for the filter, the proxy or the service.
 * @property isTransient a failure a moment may cure (the dead proxy not applied, the service not bound): the main process binds again
 *   later and the posts say «try again», not «this phone can't play» (I3d). False for a refusal for good, and when live.
 */
@Parcelize
data class SpiralPostsReady(
    val isLive: Boolean,
    val why: String,
    val webViewVersion: String,
    val isWebViewRefused: Boolean,
    val isTransient: Boolean = false,
) : Parcelable

/**
 * A slot's window (W9 § 8.3, I1b § 11): its display, size in pixels and theme, and the host's `SurfaceView.getHostToken()` (none while
 * nothing shows it). [ground] is the colour the row paints behind the post (ARGB): the kit leaves the page's background to the host, and
 * a surface below its window shows black wherever nothing is drawn. [sequence] numbers the main process's opens; `:posts` echoes it with
 * the surface it answers with.
 */
@Parcelize
data class SpiralPostOpen(
    val displayId: Int,
    val width: Int,
    val height: Int,
    val isDark: Boolean,
    val hostToken: IBinder?,
    val ground: Int,
    val sequence: Long = 0,
) : Parcelable

/**
 * One mount (W9 § 3.1): what the shell's `mount` is given, and the artifact the slot serves while it runs. The document's origin is
 * derived from [digest] in `:posts`, never sent; the [document] served there and its [policy] are the SDK's (P5), written in the main
 * process for that same origin. [title] is the post's, which the shell names its page by, at most the shell's 200 code points; empty
 * for none, and then not sent.
 */
@Parcelize
data class SpiralPostMount(
    val instanceId: String,
    val digest: String,
    val isCompiled: Boolean,
    val source: SpiralPostText,
    val document: SpiralPostText,
    val policy: String,
    val capabilities: List<String>,
    val runtimeVersion: String,
    val viewerId: String,
    val language: String,
    val textScale: Float,
    val title: String = "",
) : Parcelable

/** The slot's window, for the main process to place (I3d). Read only through its own type, never as a generic parcelable. */
@RequiresApi(SpiralPostPlay.MIN_SDK)
class SpiralPostSurface(val surfacePackage: SurfaceControlViewHost.SurfacePackage) : Parcelable {
    override fun describeContents() = Parcelable.CONTENTS_FILE_DESCRIPTOR

    override fun writeToParcel(dest: Parcel, flags: Int) = surfacePackage.writeToParcel(dest, flags)

    companion object CREATOR : Parcelable.Creator<SpiralPostSurface> {
        override fun createFromParcel(source: Parcel) = SpiralPostSurface(SurfaceControlViewHost.SurfacePackage.CREATOR.createFromParcel(source))

        override fun newArray(size: Int) = arrayOfNulls<SpiralPostSurface>(size)
    }
}

/**
 * Text that may be larger than a Binder transaction holds (an artifact's source, a roster with pictures): up to [INLINE_BYTES] inline,
 * else in a read-only shared memory region. The reader caps it ([read]); nothing is read past that cap.
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
class SpiralPostText private constructor(private val inline: String?, private val memory: SharedMemory?) : Parcelable {
    /** The text if it is at most [maxBytes] of UTF-8, else null. Releases the memory either way; read once. */
    fun read(maxBytes: Int): String? {
        inline?.let { return it.takeIf { text -> SpiralPostWire.utf8Length(text, maxBytes) != null } }
        val region = memory ?: return null
        return try {
            if (region.size > maxBytes) return null
            val buffer = region.mapReadOnly()
            try {
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                bytes.decodeToString()
            } finally {
                SharedMemory.unmap(buffer)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        } finally {
            region.close()
        }
    }

    /** Releases the sender's copy once the call that carried it was made. */
    fun close() {
        memory?.close()
    }

    override fun describeContents() = if (memory != null) Parcelable.CONTENTS_FILE_DESCRIPTOR else 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(inline)
        dest.writeTypedObject(memory, flags)
    }

    companion object {
        const val INLINE_BYTES = 32 * 1024

        fun of(text: String): SpiralPostText {
            val bytes = text.encodeToByteArray()
            if (bytes.size <= INLINE_BYTES) return SpiralPostText(text, null)
            val region = SharedMemory.create("spiral-post", bytes.size)
            val buffer = region.mapReadWrite()
            try {
                buffer.put(bytes)
            } finally {
                SharedMemory.unmap(buffer)
            }
            region.setProtect(OsConstants.PROT_READ)
            return SpiralPostText(null, region)
        }

        @JvmField
        val CREATOR = object : Parcelable.Creator<SpiralPostText> {
            override fun createFromParcel(source: Parcel) = SpiralPostText(source.readString(), source.readTypedObject(SharedMemory.CREATOR))

            override fun newArray(size: Int) = arrayOfNulls<SpiralPostText>(size)
        }
    }
}
