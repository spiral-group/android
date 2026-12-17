/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.delete

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.spiralaccount.impl.owner.DeviceOwnerCheckProvider
import io.element.android.features.spiralaccount.impl.owner.OwnerCheck
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.account.TypedHandle
import kotlinx.coroutines.launch

@Immutable
sealed interface DeleteAccountDialog {
    data object None : DeleteAccountDialog

    /** "Delete account?" with Delete and Cancel. */
    data object Confirm : DeleteAccountDialog

    /** The phone has no screen lock: the handle, typed, confirms instead (decision 112). */
    data class TypeHandle(val handle: String) : DeleteAccountDialog

    data object HandleMismatch : DeleteAccountDialog
}

@Immutable
data class DeleteAccountState(
    val dialog: DeleteAccountDialog,
    /** The request is away: a blocking wait, Back does nothing. */
    val isDeleting: Boolean,
    /** The account stays: why, closed by the person. */
    val failure: DeletionFailure?,
    val eventSink: (DeleteAccountEvent) -> Unit,
)

sealed interface DeleteAccountEvent {
    /** The page's button. */
    data object Delete : DeleteAccountEvent

    /** Delete in the confirmation: the owner check comes next. */
    data object Confirm : DeleteAccountEvent

    data class SubmitHandle(val typed: String) : DeleteAccountEvent

    /** Cancel, or OK on a failure. */
    data object Dismiss : DeleteAccountEvent
}

/** Delete account (W10 § 8.9): confirm, the owner check (or the typed handle), then [AccountDeletion]. Nothing deletes on one tap. */
@Inject
class DeleteAccountPresenter(
    private val deletion: AccountDeletion,
    private val ownerCheckProvider: DeviceOwnerCheckProvider,
    private val matrixClient: MatrixClient,
) : Presenter<DeleteAccountState> {
    @Composable
    override fun present(): DeleteAccountState {
        val scope = rememberCoroutineScope()
        val ownerCheck = ownerCheckProvider.rememberDeviceOwnerCheck()
        val progress by deletion.progress.collectAsState()
        // A dialog closes with a recreation (W10 § 1 rule 14); a deletion that runs is found again through [progress]
        var dialog by remember { mutableStateOf<DeleteAccountDialog>(DeleteAccountDialog.None) }
        var isChecking by remember { mutableStateOf(false) }

        fun handle(event: DeleteAccountEvent) {
            when (event) {
                DeleteAccountEvent.Delete -> {
                    if (progress == AccountDeletion.Progress.Running || isChecking) return
                    dialog = DeleteAccountDialog.Confirm
                }
                DeleteAccountEvent.Confirm -> {
                    if (dialog != DeleteAccountDialog.Confirm) return
                    dialog = DeleteAccountDialog.None
                    isChecking = true
                    scope.launch {
                        try {
                            when (ownerCheck.check(SpiralStrings.screen_deactivate_account_spiral_auth_reason)) {
                                OwnerCheck.Passed -> deletion.start()
                                OwnerCheck.NoDeviceCredential -> dialog = DeleteAccountDialog.TypeHandle(TypedHandle.of(matrixClient.sessionId.value))
                                OwnerCheck.Cancelled -> Unit
                            }
                        } finally {
                            isChecking = false
                        }
                    }
                }
                is DeleteAccountEvent.SubmitHandle -> {
                    if (dialog !is DeleteAccountDialog.TypeHandle) return
                    if (TypedHandle.matches(event.typed, matrixClient.sessionId.value)) {
                        dialog = DeleteAccountDialog.None
                        deletion.start()
                    } else {
                        dialog = DeleteAccountDialog.HandleMismatch
                    }
                }
                DeleteAccountEvent.Dismiss -> {
                    dialog = DeleteAccountDialog.None
                    deletion.dismissFailure()
                }
            }
        }

        return DeleteAccountState(
            dialog = dialog,
            isDeleting = progress == AccountDeletion.Progress.Running,
            failure = (progress as? AccountDeletion.Progress.Failed)?.failure,
            eventSink = ::handle,
        )
    }
}
