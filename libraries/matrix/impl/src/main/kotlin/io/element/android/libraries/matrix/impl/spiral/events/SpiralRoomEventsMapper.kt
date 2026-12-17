/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.events

import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventOrigin
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventWithRelations
import io.element.android.libraries.matrix.api.spiral.events.SpiralObservedEvent
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.events.SpiralRelationType
import org.matrix.rustcomponents.sdk.RawSendException
import org.matrix.rustcomponents.sdk.RelationTypeFilter
import org.matrix.rustcomponents.sdk.SpiralEventOrigin as RustSpiralEventOrigin
import org.matrix.rustcomponents.sdk.SpiralEventWithRelations as RustSpiralEventWithRelations
import org.matrix.rustcomponents.sdk.SpiralObservedEvent as RustSpiralObservedEvent

internal fun SpiralRelationType.map(): RelationTypeFilter = when (this) {
    SpiralRelationType.REFERENCE -> RelationTypeFilter.REFERENCE
    SpiralRelationType.ANNOTATION -> RelationTypeFilter.ANNOTATION
    SpiralRelationType.REPLACEMENT -> RelationTypeFilter.REPLACEMENT
    SpiralRelationType.THREAD -> RelationTypeFilter.THREAD
}

internal fun RustSpiralEventWithRelations.map() = SpiralEventWithRelations(
    eventJson = eventJson,
    relationsJson = relationsJson,
)

internal fun RustSpiralObservedEvent.map() = SpiralObservedEvent(
    eventId = EventId(eventId),
    eventType = eventType,
    eventJson = eventJson,
    timestamp = timestamp?.toLong(),
    origin = when (origin) {
        RustSpiralEventOrigin.SYNC -> SpiralEventOrigin.SYNC
        RustSpiralEventOrigin.PAGINATION -> SpiralEventOrigin.PAGINATION
        RustSpiralEventOrigin.CACHE -> SpiralEventOrigin.CACHE
    },
    isUnableToDecrypt = isUtd,
)

internal fun Throwable.mapRawSendException(): SpiralRawSendException = when (this) {
    is RawSendException.InsecureDevices -> SpiralRawSendException.InsecureDevices(
        devices = userDeviceMap.entries.associate { (userId, deviceIds) -> UserId(userId) to deviceIds.map(::DeviceId) },
        cause = this,
    )
    is RawSendException.IdentityViolations -> SpiralRawSendException.IdentityViolations(users.map(::UserId), this)
    is RawSendException.CrossVerificationRequired -> SpiralRawSendException.CrossVerificationRequired(this)
    is RawSendException.MaybeSent -> SpiralRawSendException.MaybeSent(this)
    is RawSendException.Generic -> SpiralRawSendException.Other(msg, details, this)
    else -> SpiralRawSendException.Other(message ?: "Unknown error", cause = this)
}
