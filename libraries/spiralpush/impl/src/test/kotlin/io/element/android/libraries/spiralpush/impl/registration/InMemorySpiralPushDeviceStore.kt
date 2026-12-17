/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

class InMemorySpiralPushDeviceStore(
    var current: SpiralPushDeviceRecord = SpiralPushDeviceRecord(),
) : SpiralPushDeviceStore {
    override suspend fun state(): SpiralPushDeviceRecord = current

    override suspend fun update(transform: (SpiralPushDeviceRecord) -> SpiralPushDeviceRecord) {
        current = transform(current)
    }

    override suspend fun reset() {
        current = SpiralPushDeviceRecord()
    }
}
