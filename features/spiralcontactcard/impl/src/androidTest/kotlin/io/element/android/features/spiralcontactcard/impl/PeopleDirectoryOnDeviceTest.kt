/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.app.PendingIntent
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spiral's People Directory (T5) through the phone's real People Provider, on an Android 17 QPR2 (API 37.2) emulator, from the side
 * of a client app such as a dialer: this test APK holds `MANAGE_CONTACTS` (an app op, allowed here from the shell) and queries the
 * system by a phone number, as `PeopleContract.Persons.Query.Builder.addPhoneQuery` would; and, holding no `BIND_DIRECTORY_SEARCH`,
 * it is refused by the installed app's directory itself.
 *
 * Not run by `gate.sh`: by hand, with the debug app installed and a match written by the card's test hook (ContactCardTestHookReceiver):
 * `assembleDebugAndroidTest`, `adb install -t`, then
 * `am instrument -w -e class …PeopleDirectoryOnDeviceTest -e directory <app package> -e number <E.164> -e name <book name|absent> …`.
 * Before ContactCardOnDeviceTest, not after it: that one removes Spiral's account, which the app takes for the person's own removal.
 */
@RunWith(AndroidJUnit4::class)
class PeopleDirectoryOnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.context
    private val arguments = InstrumentationRegistry.getArguments()
    private val directory: String? = arguments.getString("directory")
    private val number: String? = arguments.getString("number")
    private val name: String? = arguments.getString("name")

    /**
     * The guard's name is copied by hand: if it named no permission of the platform's, another app could declare that name itself and
     * read the directory. The installed app's provider and activity must name the platform's own, signature and privileged.
     */
    @Test
    @Suppress("DEPRECATION") // The flags overloads this test's minimum SDK has
    fun theGuardIsThePlatformsOwnPermission() {
        assumeTrue(directory != null)
        val packageManager = context.packageManager
        val provider = checkNotNull(packageManager.resolveContentProvider("$directory.peopledirectory", PackageManager.MATCH_DISABLED_COMPONENTS))
        val activity = packageManager.getActivityInfo(
            ComponentName(directory!!, PeopleInteractionActivity::class.java.name),
            PackageManager.MATCH_DISABLED_COMPONENTS,
        )
        val guard = "android.permission.BIND_DIRECTORY_SEARCH"
        assertThat(listOf(provider.readPermission, provider.writePermission, activity.permission)).containsExactly(guard, guard, guard)
        val permission = packageManager.getPermissionInfo(guard, 0)
        assertThat(permission.packageName).isEqualTo("android")
        assertThat(permission.protection).isEqualTo(PermissionInfo.PROTECTION_SIGNATURE)
        assertThat(permission.protectionFlags and PermissionInfo.PROTECTION_FLAG_PRIVILEGED).isNotEqualTo(0)
    }

    @Test
    fun anotherAppCannotQueryTheDirectory() {
        assumeTrue(directory != null)
        val uri = Uri.parse("content://$directory.peopledirectory/persons")
        assertThrows(SecurityException::class.java) { context.contentResolver.query(uri, null, null, null)?.close() }
    }

    @Test
    fun theSystemListsThePersonByTheirNumber() {
        assumeTrue(directory != null && number != null && name != null)
        allowManageContacts()
        val expected = name.takeIf { it != "absent" }
        // The system answers from its own store at once and syncs a miss in the background: ask again until it settles
        val deadline = SystemClock.elapsedRealtime() + WAIT_MS
        var names = query()
        while (names != listOfNotNull(expected) && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(POLL_MS)
            names = query()
        }
        assertThat(names).isEqualTo(listOfNotNull(expected))
    }

    @Test
    fun theSystemRoutesAMessageToSpiral() {
        assumeTrue(directory != null && number != null && name != null && name != "absent")
        allowManageContacts()
        // As PeopleContract.createPeopleInteractionRequest does it (37.2's framework.jar): the system mints the PendingIntent
        val extras = Bundle().apply {
            putString(PeopleContractNames.EXTRA_PEOPLE_INTERACTION_TYPE, PeopleContractNames.PEOPLE_INTERACTION_TYPE_MESSAGE)
            putParcelable(PeopleContractNames.EXTRA_PEOPLE_QUERY_ARGS, queryArgs())
        }
        val result = context.contentResolver.call(PeopleContractNames.authorityUri, "create_interaction_intent", null, extras)
        val pendingIntent = checkNotNull(result?.getParcelable("android.provider.extra.PEOPLE_INTERACTION_PENDING_INTENT", PendingIntent::class.java))
        // Minted by the system, not by this app
        assertThat(pendingIntent.creatorPackage).isNotEqualTo(context.packageName)
        pendingIntent.send()
    }

    /** Read to its end: closed at once, the command may still run when the directory is asked. */
    private fun allowManageContacts() {
        val output = instrumentation.uiAutomation.executeShellCommand("appops set ${context.packageName} MANAGE_CONTACTS allow")
        ParcelFileDescriptor.AutoCloseInputStream(output).use { while (it.read() != -1) Unit }
    }

    /** As `Persons.Query.Builder().addPhoneQuery(directory, listOf(number)).build()` makes it. */
    private fun queryArgs(): Bundle {
        val subQuery = Bundle().apply {
            putString(PeopleContractNames.QUERY_ARG_PACKAGE, directory)
            putString(PeopleContractNames.QUERY_ARG_SELECTION_TYPE, PeopleContractNames.SELECTION_TYPE_PHONE)
            putStringArray(PeopleContractNames.QUERY_ARG_SELECTION_VALUE, arrayOf(number))
        }
        return Bundle().apply { putParcelableArrayList(PeopleContractNames.QUERY_ARG_QUERIES, arrayListOf(subQuery)) }
    }

    /** The display names the People Provider gives for [number] in [directory], with the photo each has. */
    private fun query(): List<String> {
        val args = queryArgs()
        val persons = Uri.withAppendedPath(PeopleContractNames.authorityUri, PeopleContractNames.PATH_PERSONS)
        return checkNotNull(context.contentResolver.query(persons, null, args, null)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    assertThat(cursor.getString(cursor.getColumnIndexOrThrow(PeopleContractNames.PHOTO_URI))).isNull()
                    add(cursor.getString(cursor.getColumnIndexOrThrow(PeopleContractNames.DISPLAY_NAME)))
                }
            }
        }
    }

    private companion object {
        const val WAIT_MS = 90_000L
        const val POLL_MS = 2_000L
    }
}
