/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.net.Uri
import androidx.core.net.toUri

/**
 * Android 17 QPR2's People Directory (API 37.2), as the platform's `android.provider.PeopleContract` names it
 * (kb://android/identity/providers/people-directory/expose-contacts). The app compiles against 37.1, which has no such class, so the
 * names are written here: each one was read from the 37.2 emulator image's `framework.jar` (T5, 2026-12-21). `notifyChange` and
 * `requestRefresh` are `ContentResolver.refresh` on [authorityUri] there too.
 */
object PeopleContractNames {
    /** `Build.VERSION_CODES_FULL` of Android 17 QPR2: the first with a People Provider. */
    const val SDK_INT_FULL = 3_700_002

    /** `PeopleContract.AUTHORITY`: the system's People Provider. */
    const val AUTHORITY = "com.android.people"
    val authorityUri: Uri get() = "content://$AUTHORITY".toUri()

    /** The paths the system queries a directory at, as its own `Persons.CONTENT_URI` and `Groups.CONTENT_URI`. */
    const val PATH_PERSONS = "persons"
    const val PATH_GROUPS = "groups"

    const val QUERY_ARG_QUERIES = "android:query-arg-queries"
    const val QUERY_ARG_PACKAGE = "android:query-arg-package"
    const val QUERY_ARG_SELECTION_TYPE = "android:query-arg-selection-type"
    const val QUERY_ARG_SELECTION_VALUE = "android:query-arg-selection-value"
    const val QUERY_ARG_DEPENDENCY_URI = "android:query-arg-dependency-uri"

    /** `Persons.Query.SELECTION_TYPE_*`: the two a person of Spiral's can be asked by. Email and group are never Spiral's. */
    const val SELECTION_TYPE_PHONE = "selection-type-phone"
    const val SELECTION_TYPE_LOOKUP_KEY = "selection-type-lookup-key"

    /** `Persons` columns. */
    const val LOOKUP_KEY = "lookup_key"
    const val DISPLAY_NAME = "display_name"
    const val PHOTO_URI = "photo_uri"
    const val CAPABILITY = "capability"
    const val IS_KNOWN = "is_known"

    /** `Capability`. */
    const val VOICE_REACHABILITY = 1
    const val VIDEO_REACHABILITY = 2
    const val TEXT_REACHABILITY = 4

    /** `Intents`. */
    const val ACTION_START_PEOPLE_INTERACTION = "android.provider.action.START_PEOPLE_INTERACTION"
    const val EXTRA_PEOPLE_INTERACTION_TYPE = "android.provider.extra.PEOPLE_INTERACTION_TYPE"
    const val EXTRA_PEOPLE_QUERY_ARGS = "android.provider.extra.PEOPLE_QUERY_ARGS"
    const val PEOPLE_INTERACTION_TYPE_VOICE = "com.android.people.PEOPLE_INTERACTION_TYPE_VOICE"
    const val PEOPLE_INTERACTION_TYPE_VIDEO = "com.android.people.PEOPLE_INTERACTION_TYPE_VIDEO"
    const val PEOPLE_INTERACTION_TYPE_MESSAGE = "com.android.people.PEOPLE_INTERACTION_TYPE_MESSAGE"

    /** Whether the phone has a People Provider. Below it, Spiral's directory and its activity stay disabled. */
    fun isSupported(sdkIntFull: Int): Boolean = sdkIntFull >= SDK_INT_FULL
}
