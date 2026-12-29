/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding

/** The contacts permission, reading and writing together: one question of the system's, as they are one group. */
interface ContactsPermission {
    /** Reading is allowed now; asked each time, as Settings may have changed it. */
    fun canRead(): Boolean

    /** The person said no once, and the system would ask again. */
    fun wasRefusedOnce(): Boolean

    /** Asks with the system's window, which it may not show: what came of it goes to the callback of [ContactsPermissionProvider]. */
    fun ask()
}

fun interface ContactsPermissionProvider {
    /** @param onAnswer the window closed, or never showed: the permission can be read again. */
    @Composable
    fun rememberContactsPermission(onAnswer: (ContactsPermission) -> Unit): ContactsPermission
}

@ContributesBinding(AppScope::class)
class DefaultContactsPermissionProvider : ContactsPermissionProvider {
    @Composable
    override fun rememberContactsPermission(onAnswer: (ContactsPermission) -> Unit): ContactsPermission {
        val context = LocalContext.current
        val activity = LocalActivity.current
        val latestOnAnswer = rememberUpdatedState(onAnswer)
        val permission = remember(context, activity) { AndroidContactsPermission(context, activity) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { latestOnAnswer.value(permission) }
        SideEffect { permission.launch = { launcher.launch(PERMISSIONS) } }
        return permission
    }
}

private val PERMISSIONS = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)

private class AndroidContactsPermission(
    private val context: Context,
    private val activity: Activity?,
) : ContactsPermission {
    var launch: () -> Unit = {}

    override fun canRead(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    override fun wasRefusedOnce(): Boolean =
        activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.READ_CONTACTS)

    override fun ask() = launch()
}
