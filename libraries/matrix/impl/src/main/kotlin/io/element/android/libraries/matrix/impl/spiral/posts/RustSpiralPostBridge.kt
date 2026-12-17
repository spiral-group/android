/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeCode
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeRequest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostBridge
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostDocument
import org.matrix.rustcomponents.sdk.SpiralBridgeHapticStrength
import org.matrix.rustcomponents.sdk.SpiralPostCapability
import org.matrix.rustcomponents.sdk.spiralPostArtifactDocument
import org.matrix.rustcomponents.sdk.spiralPostBridgeFailure
import org.matrix.rustcomponents.sdk.spiralPostBridgeOk
import org.matrix.rustcomponents.sdk.spiralPostBridgeRequest
import org.matrix.rustcomponents.sdk.spiralPostShellCsp
import org.matrix.rustcomponents.sdk.spiralPostTime
import timber.log.Timber
import java.nio.charset.CharacterCodingException
import org.matrix.rustcomponents.sdk.SpiralBridgeCode as RustSpiralBridgeCode
import org.matrix.rustcomponents.sdk.SpiralBridgeRequest as RustSpiralBridgeRequest

/**
 * The SDK's post bridge (`spiral_post`, P5), mapped: every answer is the SDK's. Text a post wrote is made well formed before it crosses
 * ([wellFormed]); should the bindings still refuse it, the request is answered with the SDK's refusal rather than left unanswered.
 */
@ContributesBinding(AppScope::class)
class RustSpiralPostBridge : SpiralPostBridge {
    override fun request(method: String, argsJson: String, granted: Collection<SpiralAppCapability>): SpiralBridgeRequest = try {
        spiralPostBridgeRequest(method.wellFormed(), argsJson.wellFormed(), granted.map { it.toFfi() }).map()
    } catch (e: CharacterCodingException) {
        Timber.w("A post's request couldn't cross to the SDK: ${e.javaClass.simpleName}")
        SpiralBridgeRequest.Refused(failure(SpiralBridgeCode.Rejected, UNREADABLE))
    }

    override fun ok(dataJson: String?): String = try {
        spiralPostBridgeOk(dataJson?.wellFormed())
    } catch (e: CharacterCodingException) {
        Timber.w("A post's reply couldn't cross to the SDK: ${e.javaClass.simpleName}")
        failure(SpiralBridgeCode.Unavailable, "could not encode the reply")
    }

    override fun failure(code: SpiralBridgeCode, message: String): String = spiralPostBridgeFailure(code.toFfi(), message.wellFormed())

    override fun time(wallMs: Long, floorMs: Long): String = spiralPostTime(wallMs, floorMs)

    override fun artifactDocument(source: ByteArray, isCompiled: Boolean, origin: String, shellOrigin: String): SpiralPostDocument =
        spiralPostArtifactDocument(source, isCompiled, origin, shellOrigin).let { SpiralPostDocument(html = it.html, csp = it.csp) }

    override fun shellPolicy(shellOrigin: String): String = spiralPostShellCsp(shellOrigin)

    private companion object {
        const val UNREADABLE = "the request could not be read"
    }
}

private fun RustSpiralBridgeRequest.map(): SpiralBridgeRequest = when (this) {
    RustSpiralBridgeRequest.AppContext -> SpiralBridgeRequest.AppContext
    RustSpiralBridgeRequest.Members -> SpiralBridgeRequest.Members
    RustSpiralBridgeRequest.SharedRead -> SpiralBridgeRequest.SharedRead
    is RustSpiralBridgeRequest.SharedWrite -> SpiralBridgeRequest.SharedWrite(opJson = opJson, summaryJson = summaryJson)
    RustSpiralBridgeRequest.PrivateRead -> SpiralBridgeRequest.PrivateRead
    is RustSpiralBridgeRequest.PrivateWrite -> SpiralBridgeRequest.PrivateWrite(stateJson = stateJson)
    RustSpiralBridgeRequest.Time -> SpiralBridgeRequest.Time
    is RustSpiralBridgeRequest.Haptic -> SpiralBridgeRequest.Haptic(strength.map())
    RustSpiralBridgeRequest.Expand -> SpiralBridgeRequest.Expand
    is RustSpiralBridgeRequest.Refused -> SpiralBridgeRequest.Refused(replyJson)
}

private fun SpiralBridgeHapticStrength.map() = when (this) {
    SpiralBridgeHapticStrength.LIGHT -> SpiralHapticStrength.Light
    SpiralBridgeHapticStrength.MEDIUM -> SpiralHapticStrength.Medium
    SpiralBridgeHapticStrength.HEAVY -> SpiralHapticStrength.Heavy
    SpiralBridgeHapticStrength.SUCCESS -> SpiralHapticStrength.Success
    SpiralBridgeHapticStrength.WARNING -> SpiralHapticStrength.Warning
}

private fun SpiralBridgeCode.toFfi() = when (this) {
    SpiralBridgeCode.Conflict -> RustSpiralBridgeCode.CONFLICT
    SpiralBridgeCode.Gone -> RustSpiralBridgeCode.GONE
    SpiralBridgeCode.Rejected -> RustSpiralBridgeCode.REJECTED
    SpiralBridgeCode.Unavailable -> RustSpiralBridgeCode.UNAVAILABLE
    SpiralBridgeCode.Full -> RustSpiralBridgeCode.FULL
}

private fun SpiralAppCapability.toFfi() = when (this) {
    SpiralAppCapability.AppContextRead -> SpiralPostCapability.APP_CONTEXT_READ
    SpiralAppCapability.MembersBasicRead -> SpiralPostCapability.MEMBERS_BASIC_READ
    SpiralAppCapability.StateSharedRead -> SpiralPostCapability.STATE_SHARED_READ
    SpiralAppCapability.StateSharedWrite -> SpiralPostCapability.STATE_SHARED_WRITE
    SpiralAppCapability.StatePrivateRead -> SpiralPostCapability.STATE_PRIVATE_READ
    SpiralAppCapability.StatePrivateWrite -> SpiralPostCapability.STATE_PRIVATE_WRITE
    SpiralAppCapability.TimeRead -> SpiralPostCapability.TIME_READ
    SpiralAppCapability.UiHaptic -> SpiralPostCapability.UI_HAPTIC
    SpiralAppCapability.UiExpand -> SpiralPostCapability.UI_EXPAND
}
