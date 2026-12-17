/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.media

import io.element.android.libraries.androidutils.file.safeDelete
import io.element.android.libraries.mediaupload.api.MediaUploadInfo
import io.element.android.libraries.mediaupload.api.deleteJob
import java.io.File

/**
 * What one attachments preview made: the pre-processing jobs it ran (each a folder of its own, uploads/<job>/) and the pictures it
 * edited. It deletes exactly these, never a folder others share, so that one preview's send ending can't take another's files. What a
 * process death leaves behind, the session-start sweep removes.
 */
internal class PreviewFiles {
    private val prepared = mutableSetOf<MediaUploadInfo>()
    private val edited = mutableSetOf<File>()

    /** The jobs a send under way uses; [deletePrepared] leaves them. */
    private val inFlight = mutableSetOf<MediaUploadInfo>()

    @Synchronized
    fun addPrepared(info: MediaUploadInfo) {
        prepared += info
    }

    @Synchronized
    fun addEdited(file: File) {
        edited += file
    }

    @Synchronized
    fun startSending(infos: List<MediaUploadInfo>) {
        inFlight += infos
    }

    @Synchronized
    fun stopSending() {
        inFlight.clear()
    }

    /** One that went: its job is no longer needed. */
    @Synchronized
    fun deleteSent(info: MediaUploadInfo) {
        info.deleteJob()
        prepared -= info
        inFlight -= info
    }

    /** What was prepared and isn't on its way, before preparing again. */
    @Synchronized
    fun deletePrepared() {
        (prepared - inFlight).forEach { it.deleteJob() }
        prepared.retainAll(inFlight)
    }

    /** Everything this preview made: everything went, or the preview is gone and its send has ended. */
    @Synchronized
    fun deleteAll() {
        prepared.forEach { it.deleteJob() }
        edited.forEach { it.safeDelete() }
        prepared.clear()
        edited.clear()
        inFlight.clear()
    }
}
