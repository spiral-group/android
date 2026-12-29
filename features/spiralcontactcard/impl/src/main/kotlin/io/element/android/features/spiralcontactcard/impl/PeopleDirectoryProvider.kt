/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import androidx.annotation.VisibleForTesting
import androidx.core.os.BundleCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import io.element.android.libraries.architecture.bindings
import kotlinx.coroutines.runBlocking
import timber.log.Timber

@ContributesTo(AppScope::class)
interface PeopleDirectoryProviderBindings {
    fun peopleDirectorySource(): PeopleDirectorySource
}

/**
 * Spiral's People Directory on Android 17 QPR2+ (core-telecom-and-contacts.md § 6, T5; operator Q5 (b)): the provider the system's
 * People Provider queries for the people a dialer or contacts app may reach on Spiral. It lists exactly the contact card's people
 * ([PeopleDirectorySource]) under the book's own name, reachable by voice, video and message, with no photo (operator, after T0).
 *
 * Only the system reads it: the manifest guards it with `BIND_DIRECTORY_SEARCH`, which only system services hold, for reads and
 * writes alike. It is disabled below 37.2 ([PeopleDirectoryStartupHook]). Nothing can be written to it.
 *
 * Logs carry counts only.
 */
class PeopleDirectoryProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, queryArgs: Bundle?, cancellationSignal: CancellationSignal?): Cursor? {
        val columns = projection?.takeIf { it.isNotEmpty() }?.map { it }?.toTypedArray() ?: DEFAULT_COLUMNS
        return when (uri.pathSegments.singleOrNull()) {
            // Spiral has no groups to offer
            PeopleContractNames.PATH_GROUPS -> MatrixCursor(columns)
            PeopleContractNames.PATH_PERSONS -> persons(columns, subQueriesOf(queryArgs, context?.packageName))
            else -> null
        }
    }

    private fun persons(columns: Array<String>, queries: List<DirectorySubQuery>): Cursor? {
        if (queries.isEmpty()) return MatrixCursor(columns)
        val context = context ?: return null
        val people = runBlocking { sourceOf(context).people() }.getOrElse {
            // Not "nobody": the system keeps what it had
            Timber.w("The People Directory could not be read: ${it.javaClass.simpleName}")
            return null
        }
        val rows = answerDirectory(queries, people)
        Timber.i("People Directory: ${rows.size} rows for ${queries.joinToString { "${it.selectionType} × ${it.values.size}" }}")
        return cursorOf(columns, rows)
    }

    /** The 5-argument query carries no sub-queries: nobody. */
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? =
        query(uri, projection, null as Bundle?, null)

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        /** `Persons`' columns and the two the system files each row under. */
        val DEFAULT_COLUMNS = arrayOf(
            PeopleContractNames.LOOKUP_KEY,
            PeopleContractNames.DISPLAY_NAME,
            PeopleContractNames.PHOTO_URI,
            PeopleContractNames.CAPABILITY,
            PeopleContractNames.IS_KNOWN,
            PeopleContractNames.QUERY_ARG_SELECTION_TYPE,
            PeopleContractNames.QUERY_ARG_SELECTION_VALUE,
        )

        /** Every person of Spiral's can be called, video called and written to. */
        const val CAPABILITY = PeopleContractNames.VOICE_REACHABILITY or PeopleContractNames.VIDEO_REACHABILITY or
            PeopleContractNames.TEXT_REACHABILITY

        @VisibleForTesting
        internal var sourceOf: (Context) -> PeopleDirectorySource = { it.bindings<PeopleDirectoryProviderBindings>().peopleDirectorySource() }

        /** The sub-queries of [queryArgs] meant for [packageName] (a sub-query that names no package is too). */
        fun subQueriesOf(queryArgs: Bundle?, packageName: String?): List<DirectorySubQuery> {
            queryArgs ?: return emptyList()
            val bundles = BundleCompat.getParcelableArrayList(queryArgs, PeopleContractNames.QUERY_ARG_QUERIES, Bundle::class.java).orEmpty()
            return bundles.mapNotNull { bundle ->
                val target = bundle.getString(PeopleContractNames.QUERY_ARG_PACKAGE)
                if (target != null && target != packageName) return@mapNotNull null
                DirectorySubQuery(
                    selectionType = bundle.getString(PeopleContractNames.QUERY_ARG_SELECTION_TYPE),
                    values = bundle.getStringArray(PeopleContractNames.QUERY_ARG_SELECTION_VALUE).orEmpty().toList(),
                )
            }
        }

        /** No photo (operator, after T0): Spiral's avatars have no public URL, and the book's photo shows through the card. */
        fun cursorOf(columns: Array<String>, rows: List<DirectoryRow>): MatrixCursor = MatrixCursor(columns, rows.size).apply {
            rows.forEach { row ->
                addRow(
                    columns.map { column ->
                        when (column) {
                            PeopleContractNames.LOOKUP_KEY -> row.person.lookupKey
                            PeopleContractNames.DISPLAY_NAME -> row.person.displayName
                            PeopleContractNames.CAPABILITY -> CAPABILITY
                            // In the person's own book
                            PeopleContractNames.IS_KNOWN -> 1
                            PeopleContractNames.QUERY_ARG_SELECTION_TYPE -> row.selectionType
                            PeopleContractNames.QUERY_ARG_SELECTION_VALUE -> row.selectionValue
                            else -> null
                        }
                    }
                )
            }
        }
    }
}
