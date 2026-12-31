package app.ciphra.ui.backup

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import app.ciphra.R
import app.ciphra.ui.newPasswordFields
import app.ciphra.ui.SecretField
import app.ciphra.ui.rememberSecretField
import app.ciphra.ui.takeChars
import java.time.LocalDate

@Composable
fun ColumnScope.BackupContent(viewModel: BackupViewModel) {
    val password = rememberSecretField()
    val confirmation = rememberSecretField()
    val create = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) {
        viewModel.exportTo(it?.toString())
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { viewModel.restoreFrom(it?.toString()) }
    LaunchedEffect(viewModel.chooseDestination) {
        if (!viewModel.chooseDestination) return@LaunchedEffect
        viewModel.destinationOpened()
        try {
            create.launch("ciphra-${LocalDate.now()}.ciphra")
        } catch (_: ActivityNotFoundException) {
            viewModel.show(R.string.error_no_picker)
        }
    }

    Text(stringResource(R.string.export_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.export_text))
    val valid = newPasswordFields(password, confirmation, R.string.backup_password, R.string.confirm_backup_password)
    Button(
        onClick = {
            confirmation.takeChars().fill('\u0000')
            viewModel.prepareExport(password.takeChars())
        },
        enabled = valid && !viewModel.busy,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.export_action)) }
    HorizontalDivider()
    Text(stringResource(R.string.restore_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.restore_text))
    OutlinedButton(
        onClick = {
            try {
                // Cada provedor atribui um tipo diferente à extensão, então não dá para filtrar.
                open.launch(arrayOf("*/*"))
            } catch (_: ActivityNotFoundException) {
                viewModel.show(R.string.error_no_picker)
            }
        },
        enabled = !viewModel.busy,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.restore_choose)) }
    BackupStatus(viewModel)
}

@Composable
fun ColumnScope.RestoreContent(viewModel: BackupViewModel) {
    val password = rememberSecretField()
    val canSubmit = password.text.isNotEmpty() && !viewModel.busy
    val submit = { if (canSubmit) viewModel.restore(password.takeChars()) }
    Text(stringResource(R.string.restore_password_text))
    SecretField(password, R.string.backup_password, ImeAction.Done, onDone = submit)
    Button(onClick = submit, enabled = canSubmit, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.restore_action))
    }
    BackupStatus(viewModel)
}

@Composable
private fun BackupStatus(viewModel: BackupViewModel) {
    if (viewModel.busy) CircularProgressIndicator()
    val text = viewModel.restored?.let { stringResource(R.string.restore_done, it.added, it.updated, it.unchanged) }
        ?: viewModel.message?.let { stringResource(it) }
        ?: return
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleSmall)
}
