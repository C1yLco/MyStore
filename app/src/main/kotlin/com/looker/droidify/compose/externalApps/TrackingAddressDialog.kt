package com.looker.droidify.compose.externalApps

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.looker.droidify.R
import com.looker.droidify.external.ExternalApp

@Composable
internal fun TrackingAddressRow(app: ExternalApp, onEdit: () -> Unit) {
    val context = LocalContext.current
    Column {
        Text(stringResource(R.string.tracking_address), style = MaterialTheme.typography.labelMedium)
        Text(app.webUrl, style = MaterialTheme.typography.bodyMedium)
        Row {
            TextButton(onClick = { copyTrackingAddress(context, app.webUrl) }) {
                Text(stringResource(R.string.tracking_copy))
            }
            if (!ExternalApp.isSelfUpdateSource(app.key)) {
                TextButton(onClick = onEdit) { Text(stringResource(R.string.tracking_edit)) }
            }
        }
    }
}

internal fun copyTrackingAddress(context: Context, url: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.tracking_address), url))
    if (Build.VERSION.SDK_INT < 33) {
        Toast.makeText(context, R.string.tracking_copied, Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun TrackingAddressDialog(
    app: ExternalApp,
    viewModel: ExternalAppsViewModel,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
) {
    var url by rememberSaveable(app.key) { mutableStateOf(app.webUrl) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.tracking_edit_address)) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it; error = null },
                modifier = Modifier.fillMaxWidth(),
                enabled = !saving,
                singleLine = true,
                isError = error != null,
                supportingText = { error?.let { Text(it) } },
                label = { Text(stringResource(R.string.tracking_address)) },
            )
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    saving = true
                    viewModel.editTrackingAddress(app, url, onSaved) {
                        saving = false
                        error = it
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
