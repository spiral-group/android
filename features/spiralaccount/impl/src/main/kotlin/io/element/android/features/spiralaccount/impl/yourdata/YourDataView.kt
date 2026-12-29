/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.yourdata

import android.content.Intent
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.os.ConfigurationCompat
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.androidutils.system.createChooserWithoutSpiral
import io.element.android.libraries.core.data.tryOrNull
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.dateformatter.api.spiral.MonthCase
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralPreferencePage
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.utils.snackbar.LocalSnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

/** Your data (W10 § 8.5). */
@Composable
fun YourDataView(
    state: YourDataState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarMessage by LocalSnackbarDispatcher.current.collectSnackbarMessageAsState()
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = snackbarMessage)
    SpiralPreferencePage(
        modifier = modifier,
        onBackClick = onBackClick,
        title = stringResource(SpiralStrings.screen_your_data_title),
        snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.navigationBarsPadding()) },
    ) {
        Column(modifier = Modifier.spiralReadableWidth()) {
            PreferenceCategory(showTopDivider = false) {
                ListItem(
                    content = { Text(stringResource(SpiralStrings.screen_your_data_export_account)) },
                    leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Download())),
                    trailingContent = progressIf(state.exporting == ExportTarget.Account),
                    enabled = state.exporting == null,
                    onClick = { state.eventSink(YourDataEvent.ExportAccount) },
                )
                Footer(stringResource(SpiralStrings.screen_your_data_export_account_footer))
            }
            PreferenceCategory(title = stringResource(SpiralStrings.screen_your_data_calls_section)) {
                CallsSection(state)
                Footer(stringResource(SpiralStrings.screen_your_data_calls_footer))
            }
            PreferenceCategory {
                ListItem(
                    content = { Text(stringResource(SpiralStrings.screen_your_data_memory_title)) },
                    supportingContent = { Text(stringResource(SpiralStrings.screen_your_data_memory_description)) },
                    leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.User())),
                )
            }
        }
    }
}

@Composable
private fun CallsSection(state: YourDataState) = Column {
    when (val calls = state.calls) {
        CallsState.Loading -> repeat(3) { CallPlaceholder() }
        CallsState.Failed -> ListItem(
            content = { Text(stringResource(SpiralStrings.screen_your_data_calls_load_failed)) },
            trailingContent = ListItemContent.Custom {
                TextButton(text = stringResource(CommonStrings.action_retry), onClick = { state.eventSink(YourDataEvent.RetryCalls) })
            },
            onClick = { state.eventSink(YourDataEvent.RetryCalls) },
        )
        is CallsState.Loaded -> {
            if (calls.rows.isEmpty()) {
                ListItem(content = { Text(stringResource(SpiralStrings.screen_your_data_calls_empty)) })
            }
            calls.rows.forEach { row ->
                ListItem(
                    content = { Text(row.roomName ?: stringResource(SpiralStrings.screen_your_data_call_unknown_room)) },
                    supportingContent = { Text(callDescription(row)) },
                    trailingContent = progressIf(state.exporting == ExportTarget.Call(row.id)),
                    enabled = state.exporting == null,
                    onClick = { state.eventSink(YourDataEvent.ExportCall(row.id)) },
                )
            }
            if (calls.nextCursor != null) {
                ListItem(
                    content = { Text(stringResource(CommonStrings.action_load_more)) },
                    trailingContent = progressIf(calls.isLoadingMore),
                    enabled = !calls.isLoadingMore,
                    onClick = { state.eventSink(YourDataEvent.LoadMoreCalls) },
                )
            }
        }
    }
}

private fun progressIf(isShown: Boolean): ListItemContent? = if (isShown) {
    ListItemContent.Custom { CircularProgressIndicator(modifier = Modifier.size(24.dp)) }
} else {
    null
}

/** «9 Oct, 14:23 · 25 min», or «… · Ongoing» for a call that hasn't ended, joined by the language's separator (iOS's `callDescription`). */
@Composable
private fun callDescription(row: CallRow): String {
    val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.ROOT
    val pattern = DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(LocalContext.current)) "dMMMHHmm" else "dMMMhmma")
    val date = MonthCase.ofPattern(pattern, locale).format(row.startedAt.atZone(ZoneId.systemDefault()))
    val separator = stringResource(SpiralStrings.common_call_length_separator)
    val endedAt = row.endedAt ?: return date + separator + stringResource(SpiralStrings.screen_your_data_call_ongoing)
    val talkStartedAt = row.talkStartedAt ?: return date
    return date + separator + formatDuration(Duration.between(talkStartedAt, endedAt), locale)
}

/** Two units at most, abbreviated, as iOS: «1 hr, 5 min», «25 min», «40 sec». */
internal fun formatDuration(duration: Duration, locale: Locale): String {
    val seconds = duration.seconds.coerceAtLeast(0)
    val measures = buildList {
        if (seconds >= 3600) add(Measure(seconds / 3600, MeasureUnit.HOUR))
        if (seconds % 3600 >= 60) add(Measure(seconds % 3600 / 60, MeasureUnit.MINUTE))
        if (seconds % 60 > 0 || isEmpty()) add(Measure(seconds % 60, MeasureUnit.SECOND))
    }.take(2)
    return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT).formatMeasures(*measures.toTypedArray())
}

/** Three rows' shape after a short wait (W10 § 1 rule 3); one element for TalkBack. */
@Composable
private fun CallPlaceholder() {
    var isShown by remember { mutableStateOf(false) }
    val isPreview = LocalInspectionMode.current
    LaunchedEffect(Unit) {
        delay(250.milliseconds)
        isShown = true
    }
    val loading = stringResource(CommonStrings.common_loading)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .clearAndSetSemantics { contentDescription = loading },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isShown || isPreview) {
            PlaceholderAtom(width = 140.dp, height = 16.dp)
            PlaceholderAtom(width = 100.dp, height = 12.dp)
        }
    }
}

@Composable
private fun Footer(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = ElementTheme.typography.fontBodySmRegular,
        color = ElementTheme.colors.textSecondary,
    )
}

/** The system's share sheet for an export; the file goes when it closes, whatever the person did there. At the node: it needs the activity. */
@Composable
internal fun ShareSheet(file: File?, onClose: () -> Unit) {
    val context = LocalContext.current
    val latestOnClose by rememberUpdatedState(onClose)
    // The sheet is opened once per file: a recreated page waits for its result instead of opening another
    var openedFor by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        openedFor = null
        latestOnClose()
    }
    LaunchedEffect(file) {
        file ?: return@LaunchedEffect
        if (openedFor == file.path) return@LaunchedEffect
        val uri = tryOrNull(onException = { Timber.w(it, "The export can't be shared") }) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
        if (uri == null) {
            latestOnClose()
            return@LaunchedEffect
        }
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/json")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        openedFor = file.path
        runCatchingExceptions { launcher.launch(createChooserWithoutSpiral(context, send)) }
            .onFailure {
                Timber.w(it, "No share sheet")
                latestOnClose()
            }
    }
}

internal class YourDataStatePreviewParam : PreviewParameterProvider<YourDataState> {
    private val start = Instant.parse("2026-10-09T14:23:00Z")
    private val rows = persistentListOf(
        CallRow("1", "Olena", start, start.plusSeconds(25 * 60), start),
        CallRow("2", null, start, null, start),
        CallRow("3", "A room with a rather long name that doesn't fit on one line of the page", start, start.plusSeconds(40), start),
    )

    override val values = sequenceOf(
        aYourDataState(),
        aYourDataState(calls = CallsState.Loaded(rows, nextCursor = "next", isLoadingMore = false)),
        aYourDataState(calls = CallsState.Loaded(rows, nextCursor = null, isLoadingMore = false), exporting = ExportTarget.Call("1")),
        aYourDataState(calls = CallsState.Loaded(persistentListOf(), nextCursor = null, isLoadingMore = false), exporting = ExportTarget.Account),
        aYourDataState(calls = CallsState.Failed),
    )
}

internal fun aYourDataState(
    calls: CallsState = CallsState.Loading,
    exporting: ExportTarget? = null,
) = YourDataState(exporting = exporting, calls = calls, shareFile = null, eventSink = {})

@PreviewsDayNight
@Composable
internal fun YourDataViewPreview(@PreviewParameter(YourDataStatePreviewParam::class) state: YourDataState) = ElementPreview {
    YourDataView(state = state, onBackClick = {})
}
