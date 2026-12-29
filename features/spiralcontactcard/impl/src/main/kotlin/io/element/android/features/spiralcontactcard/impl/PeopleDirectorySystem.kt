/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import io.element.android.features.enterprise.api.AppStartupHook
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/** `Build.VERSION.SDK_INT_FULL`, or the major version × 100 000 before Android 16 has it. */
fun interface SdkIntFull {
    fun get(): Int
}

@ContributesBinding(AppScope::class)
class AndroidSdkIntFull : SdkIntFull {
    override fun get(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) Build.VERSION.SDK_INT_FULL else Build.VERSION.SDK_INT * SDK_FULL_FACTOR

    private companion object {
        const val SDK_FULL_FACTOR = 100_000
    }
}

/** The directory's provider and activity, disabled in the manifest. */
fun interface PeopleDirectoryComponents {
    fun setEnabled(enabled: Boolean)
}

@ContributesBinding(AppScope::class)
class AndroidPeopleDirectoryComponents(@ApplicationContext private val context: Context) : PeopleDirectoryComponents {
    /** Enabled, or back to the manifest's disabled; only when that changes, so the system isn't told of a change at each start. */
    override fun setEnabled(enabled: Boolean) {
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val packageManager = context.packageManager
        listOf(PeopleDirectoryProvider::class.java, PeopleInteractionActivity::class.java).forEach { component ->
            val name = ComponentName(context, component)
            if (packageManager.getComponentEnabledSetting(name) != state) {
                packageManager.setComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP)
            }
        }
    }
}

/**
 * The People Directory exists on Android 17 QPR2+ only (T5): at the app's start its provider and activity are enabled there, and left
 * disabled below, where nothing would query them.
 */
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class)
class PeopleDirectoryStartupHook(
    private val sdkIntFull: SdkIntFull,
    private val components: PeopleDirectoryComponents,
) : AppStartupHook {
    private val started = AtomicBoolean(false)

    /** Once per process: `MainActivity` runs the hooks at each `onCreate`. */
    override suspend fun onAppStartup(activity: Activity) {
        if (!started.compareAndSet(false, true)) return
        runCatchingExceptions { components.setEnabled(PeopleContractNames.isSupported(sdkIntFull.get())) }
            .onFailure { Timber.w("The People Directory could not be set up: ${it.javaClass.simpleName}") }
    }
}

/** The system's People Provider, as Spiral tells it of a change. */
interface PeopleProviderClient {
    /**
     * `PeopleContract.Directory.notifyChange` for the persons the system files under these [phones] and [lookupKeys]: it reads them
     * from the directory again soon. Not rate-limited as [requestRefresh] is.
     */
    fun notifyChange(phones: Collection<String>, lookupKeys: Collection<String>): Boolean

    /** `PeopleContract.Directory.requestRefresh`: everything again, when the system next allows (it drops repeated requests). */
    fun requestRefresh(): Boolean
}

@ContributesBinding(AppScope::class)
class AndroidPeopleProviderClient(@ApplicationContext private val context: Context) : PeopleProviderClient {
    // Called only on 37.2+ (SpiralPeopleDirectoryNotifier checks); ContentResolver.refresh is API 26
    @RequiresApi(Build.VERSION_CODES.O)
    override fun notifyChange(phones: Collection<String>, lookupKeys: Collection<String>): Boolean {
        val subQueries = ArrayList<Bundle>()
        if (phones.isNotEmpty()) subQueries += subQuery(PeopleContractNames.SELECTION_TYPE_PHONE, phones)
        if (lookupKeys.isNotEmpty()) subQueries += subQuery(PeopleContractNames.SELECTION_TYPE_LOOKUP_KEY, lookupKeys)
        if (subQueries.isEmpty()) return true
        // As the platform's notifyChange builds it (37.2's framework.jar)
        val extras = Bundle().apply {
            val persons = Uri.withAppendedPath(PeopleContractNames.authorityUri, PeopleContractNames.PATH_PERSONS)
            putParcelable(PeopleContractNames.QUERY_ARG_DEPENDENCY_URI, persons)
            putParcelableArrayList(PeopleContractNames.QUERY_ARG_QUERIES, subQueries)
        }
        return context.contentResolver.refresh(PeopleContractNames.authorityUri, extras, null)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    override fun requestRefresh(): Boolean = context.contentResolver.refresh(PeopleContractNames.authorityUri, null, null)

    private fun subQuery(type: String, values: Collection<String>) = Bundle().apply {
        putString(PeopleContractNames.QUERY_ARG_PACKAGE, context.packageName)
        putString(PeopleContractNames.QUERY_ARG_SELECTION_TYPE, type)
        putStringArray(PeopleContractNames.QUERY_ARG_SELECTION_VALUE, values.toTypedArray())
    }
}

/** The lookup keys of the people the directory last told the system of: the ones it may still hold. Opaque ids, no number or name. */
interface PeopleDirectoryMemory {
    var told: Set<String>
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidPeopleDirectoryMemory(@ApplicationContext private val context: Context) : PeopleDirectoryMemory {
    private val preferences by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override var told: Set<String>
        get() = preferences.getStringSet(TOLD, null).orEmpty().toSet()
        set(value) = preferences.edit { putStringSet(TOLD, value) }

    private companion object {
        const val FILE = "spiral_people_directory"
        const val TOLD = "told"
    }
}

/**
 * When the card's people change, the system reads them from the directory again, so a person whose match is gone leaves its surfaces,
 * and one found appears. A targeted change, as Google asks for single records: the numbers of everyone listed now, and the keys of
 * everyone listed now or told of before, so the ones gone are read again and found gone. `requestRefresh` alone isn't enough: the
 * system drops a second one from the same app for a while (seen on the 37.2 emulator), so it is added only when nobody is left.
 *
 * The book observer ([ContactCardStartupHook]) tells of a change after every change in the phone's contacts, Spiral's own writes
 * included: the same people as the last notice the system accepted in this process are not sent again. A renamed person differs by name.
 *
 * Logs carry counts only.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SpiralPeopleDirectoryNotifier(
    private val sdkIntFull: SdkIntFull,
    private val client: PeopleProviderClient,
    private val source: PeopleDirectorySource,
    private val memory: PeopleDirectoryMemory,
) : ContactCardChanges {
    private val mutex = Mutex()

    /** The people of the last notice the system accepted, in this process only: names stay in memory, never on disk. */
    private var lastAccepted: Set<DirectoryPerson>? = null

    override suspend fun changed() = mutex.withLock {
        if (!PeopleContractNames.isSupported(sdkIntFull.get())) return@withLock
        val people = source.people().getOrElse {
            Timber.w("People Directory: not read, the system not told: ${it.javaClass.simpleName}")
            return@withLock
        }
        if (people.toSet() == lastAccepted) return@withLock
        val keys = people.mapTo(LinkedHashSet()) { it.lookupKey }
        val phones = people.flatMapTo(LinkedHashSet()) { person -> person.numbers.map { it.value } }
        // A notice the system turned down keeps every key it may hold, those told before and those just listed: the next change tells of
        // them again, so a person who leaves meanwhile is still found gone
        runCatchingExceptions {
            val accepted = client.notifyChange(phones, memory.told + keys) && (people.isNotEmpty() || client.requestRefresh())
            memory.told = if (accepted) keys else memory.told + keys
            lastAccepted = people.toSet().takeIf { accepted }
            accepted
        }
            .onSuccess { accepted ->
                if (accepted) {
                    Timber.i("People Directory: the system told of ${keys.size} people")
                } else {
                    Timber.w("People Directory: the system turned the notice down")
                }
            }
            .onFailure {
                lastAccepted = null
                Timber.w("People Directory: the system could not be told: ${it.javaClass.simpleName}")
            }
        Unit
    }
}
