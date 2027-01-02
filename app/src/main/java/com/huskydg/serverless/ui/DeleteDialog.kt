package com.huskydg.serverless.ui

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.huskydg.serverless.R

/** Confirms a deletion; after a failed one also offers to forget the Worker locally. */
@Composable
fun DeleteDialog(
    scriptName: String,
    busy: Boolean,
    error: String?,
    onDelete: (localOnly: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.delete_worker)) },
        text = {
            Text(
                if (error == null) stringResource(R.string.delete_warning, scriptName)
                else stringResource(R.string.delete_failed, error)
            )
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = { onDelete(error != null) }) {
                Text(stringResource(if (error == null) R.string.delete else R.string.remove_local))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )
}
