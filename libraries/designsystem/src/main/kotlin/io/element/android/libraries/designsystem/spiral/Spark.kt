/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.annotation.DrawableRes
import io.element.android.libraries.designsystem.R

/** Spark, Spiral's character, in the poses the app draws. */
enum class Spark(@DrawableRes val drawable: Int) {
    Shield(R.drawable.spiral_spark_shield),
    Translate(R.drawable.spiral_spark_translate),
    Point(R.drawable.spiral_spark_point),
    Joy(R.drawable.spiral_spark_joy),
    Listen(R.drawable.spiral_spark_listen),
    Phone(R.drawable.spiral_spark_phone),
    Offline(R.drawable.spiral_spark_offline),
    Invite(R.drawable.spiral_spark_invite),
}
