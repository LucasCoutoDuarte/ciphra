package app.ciphra.ui.vault

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import app.ciphra.CiphraApp
import app.ciphra.R
import app.ciphra.backup.SafDocuments
import app.ciphra.ui.AuthViewModel
import app.ciphra.ui.SettingsContent
import app.ciphra.ui.backup.BackupContent
import app.ciphra.ui.backup.BackupViewModel
import app.ciphra.ui.backup.RestoreContent
import app.ciphra.vault.CharacterSet
import app.ciphra.vault.PasswordGenerator
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
fun VaultHome(app: CiphraApp, authViewModel: AuthViewModel) {
    val viewModel = viewModel { VaultViewModel(app.session, app.repository, app.clipboard) }
    val snackbar = remember { SnackbarHostState() }
    val notice = viewModel.notice?.let { stringResource(it) }
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.showSnackbar(notice)
            viewModel.noticeShown()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.hidePassword() }

    val backup = viewModel { BackupViewModel(app.backup, SafDocuments(app.contentResolver)) }
    LaunchedEffect(backup.restored) { if (backup.restored != null) viewModel.reload() }
    val leaveBackup = {
        backup.clearMessages()
        viewModel.openSettings()
    }
    if (backup.pendingRestore != null) {
        val cancel = { backup.restoreFrom(null) }
        BackHandler(onBack = cancel)
        Page(stringResource(R.string.restore_title), snackbar, onBack = cancel) { RestoreContent(backup) }
        return
    }
    // O resultado aparece mesmo que o cofre tenha bloqueado durante a escolha do arquivo.
    if (viewModel.screen == VaultScreen.Backup || backup.message != null || backup.restored != null) {
        BackHandler(onBack = leaveBackup)
        Page(stringResource(R.string.backup), snackbar, onBack = leaveBackup) { BackupContent(backup) }
        return
    }

    when (val screen = viewModel.screen) {
        VaultScreen.List -> ListScreen(viewModel, snackbar, onLock = app.session::lock)
        VaultScreen.Settings -> {
            BackHandler(onBack = viewModel::openList)
            Page(stringResource(R.string.settings), snackbar, onBack = viewModel::openList) {
                SettingsContent(app, authViewModel)
                OutlinedButton(onClick = viewModel::openBackup, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.backup))
                }
            }
        }
        VaultScreen.Backup -> Unit
        is VaultScreen.Detail -> DetailScreen(screen, viewModel, snackbar)
        is VaultScreen.Edit -> EditScreen(screen, viewModel, snackbar)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListScreen(viewModel: VaultViewModel, snackbar: SnackbarHostState, onLock: () -> Unit) = Scaffold(
    topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.app_name)) },
            actions = {
                BarIcon(R.drawable.ic_settings, R.string.settings, viewModel::openSettings)
                BarIcon(R.drawable.ic_lock, R.string.lock_now, onLock)
            },
        )
    },
    floatingActionButton = {
        FloatingActionButton(onClick = { viewModel.openEditor(null) }) {
            Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_credential))
        }
    },
    snackbarHost = { SnackbarHost(snackbar) },
) { padding ->
    Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
        if (viewModel.isEmpty) {
            if (!viewModel.busy) Text(stringResource(R.string.empty_vault), Modifier.padding(24.dp))
            return@Column
        }
        OutlinedTextField(
            state = viewModel.query,
            label = { Text(stringResource(R.string.search)) },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = PlainText,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        if (viewModel.categories.isNotEmpty()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = viewModel.category == null,
                    onClick = { viewModel.selectCategory(null) },
                    label = { Text(stringResource(R.string.all_categories)) },
                )
                for (category in viewModel.categories) {
                    FilterChip(
                        selected = viewModel.category == category,
                        onClick = { viewModel.selectCategory(category) },
                        label = { Text(category) },
                    )
                }
            }
        }
        if (viewModel.items.isEmpty()) Text(stringResource(R.string.no_results), Modifier.padding(24.dp))
        // O espaço no fim evita que o botão flutuante cubra o último item.
        LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
            items(viewModel.items, key = { it.id.toString() }) { item ->
                ListItem(
                    headlineContent = { OneLine(item.title) },
                    supportingContent = item.username.takeIf { it.isNotEmpty() }?.let { { OneLine(it) } },
                    modifier = Modifier.clickable { viewModel.openDetail(item.id) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailScreen(screen: VaultScreen.Detail, viewModel: VaultViewModel, snackbar: SnackbarHostState) {
    var confirmDelete by remember { mutableStateOf(false) }
    val item = screen.item
    BackHandler(onBack = viewModel::openList)
    Page(
        item.title,
        snackbar,
        onBack = viewModel::openList,
        actions = { TextButton(onClick = { viewModel.openEditor(item.id) }) { Text(stringResource(R.string.edit)) } },
    ) {
        if (item.username.isNotEmpty()) {
            Field(R.string.field_username, item.username)
            OutlinedButton(onClick = { viewModel.copyUsername(item) }) { Text(stringResource(R.string.copy_username)) }
        }
        val revealed = viewModel.revealed
        Label(R.string.field_password)
        if (revealed == null) {
            Text(stringResource(R.string.password_hidden))
        } else {
            Text(revealed, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = viewModel::togglePassword) {
                Text(stringResource(if (revealed == null) R.string.show else R.string.hide))
            }
            OutlinedButton(onClick = { viewModel.copyPassword(item.id) }) {
                Text(stringResource(R.string.copy_password))
            }
        }
        if (item.url.isNotEmpty()) Field(R.string.field_url, item.url)
        if (item.category.isNotEmpty()) Field(R.string.field_category, item.category)
        if (screen.notes.isNotEmpty()) Field(R.string.field_notes, screen.notes)
        val updated = remember(screen.updatedAt) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(screen.updatedAt))
        }
        Text(stringResource(R.string.updated_at, updated), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { confirmDelete = true }) {
            Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
        }
    }
    if (confirmDelete) {
        Confirm(
            title = R.string.delete_title,
            text = R.string.delete_text,
            confirm = R.string.delete,
            dismiss = R.string.cancel,
            onDismiss = { confirmDelete = false },
            onConfirm = { viewModel.delete(item.id) },
        )
    }
}

@Composable
private fun EditScreen(screen: VaultScreen.Edit, viewModel: VaultViewModel, snackbar: SnackbarHostState) {
    var confirmDiscard by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    val form = viewModel.form
    val leave = { if (form.changed) confirmDiscard = true else viewModel.closeEditor() }
    BackHandler(onBack = leave)
    Page(
        stringResource(if (screen.id == null) R.string.add_credential else R.string.edit_credential),
        snackbar,
        onBack = leave,
        actions = {
            TextButton(onClick = viewModel::save, enabled = !viewModel.busy) { Text(stringResource(R.string.save)) }
        },
    ) {
        PlainField(form.title, R.string.field_title)
        PlainField(form.username, R.string.field_username)
        OutlinedSecureTextField(
            state = form.password,
            label = { Text(stringResource(R.string.field_password)) },
            textObfuscationMode = if (showPassword) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
            inputTransformation = InputTransformation.maxLength(SHORT_LIMIT),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            trailingIcon = {
                TextButton(onClick = { showPassword = !showPassword }) {
                    Text(stringResource(if (showPassword) R.string.hide else R.string.show))
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        GeneratorPanel(onGenerate = { length, sets ->
            viewModel.generate(length, sets)
            showPassword = true
        })
        PlainField(form.url, R.string.field_url, KeyboardType.Uri)
        PlainField(form.category, R.string.field_category)
        PlainField(form.notes, R.string.field_notes, limit = NOTES_LIMIT, multiline = true)
    }
    if (confirmDiscard) {
        Confirm(
            title = R.string.discard_title,
            text = null,
            confirm = R.string.discard,
            dismiss = R.string.keep_editing,
            onDismiss = { confirmDiscard = false },
            onConfirm = viewModel::closeEditor,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeneratorPanel(onGenerate: (Int, Set<CharacterSet>) -> Unit) {
    var length by remember { mutableIntStateOf(PasswordGenerator.DEFAULT_LENGTH) }
    var sets by remember { mutableStateOf(CharacterSet.entries.toSet()) }
    Column {
        Text(stringResource(R.string.generator), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.generator_length, length))
        Slider(
            value = length.toFloat(),
            onValueChange = { length = it.roundToInt() },
            valueRange = PasswordGenerator.MIN_LENGTH.toFloat()..PasswordGenerator.MAX_LENGTH.toFloat(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (set in CharacterSet.entries) {
                FilterChip(
                    selected = set in sets,
                    onClick = { sets = if (set in sets) sets - set else sets + set },
                    label = { Text(stringResource(set.label())) },
                )
            }
        }
        OutlinedButton(onClick = { onGenerate(length, sets) }, enabled = sets.isNotEmpty()) {
            Text(stringResource(R.string.generate))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Page(
    title: String,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = Scaffold(
    topBar = {
        TopAppBar(
            title = { OneLine(title) },
            navigationIcon = { BarIcon(R.drawable.ic_back, R.string.back, onBack) },
            actions = actions,
        )
    },
    snackbarHost = { SnackbarHost(snackbar) },
) { padding ->
    Column(
        Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun Confirm(
    @StringRes title: Int,
    @StringRes text: Int?,
    @StringRes confirm: Int,
    @StringRes dismiss: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(title)) },
    text = text?.let { { Text(stringResource(it)) } },
    confirmButton = {
        Button(onClick = {
            onDismiss()
            onConfirm()
        }) { Text(stringResource(confirm)) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(dismiss)) } },
)

@Composable
private fun PlainField(
    state: TextFieldState,
    @StringRes label: Int,
    keyboardType: KeyboardType = KeyboardType.Text,
    limit: Int = SHORT_LIMIT,
    multiline: Boolean = false,
) = OutlinedTextField(
    state = state,
    label = { Text(stringResource(label)) },
    lineLimits = if (multiline) TextFieldLineLimits.MultiLine(3, 8) else TextFieldLineLimits.SingleLine,
    inputTransformation = InputTransformation.maxLength(limit),
    keyboardOptions = PlainText.copy(keyboardType = keyboardType),
    modifier = Modifier.fillMaxWidth(),
)

@Composable
private fun Field(@StringRes label: Int, value: String) = Column {
    Label(label)
    Text(value)
}

@Composable
private fun Label(@StringRes text: Int) = Text(
    stringResource(text),
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun OneLine(text: String) = Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun BarIcon(@DrawableRes icon: Int, @StringRes description: Int, onClick: () -> Unit) =
    IconButton(onClick = onClick) { Icon(painterResource(icon), stringResource(description)) }

/** Sem correção automática, para o teclado aprender menos sobre o que é digitado. */
private val PlainText = KeyboardOptions(autoCorrectEnabled = false)

private const val SHORT_LIMIT = 1_000
private const val NOTES_LIMIT = 10_000

@StringRes
private fun CharacterSet.label(): Int = when (this) {
    CharacterSet.LOWERCASE -> R.string.set_lowercase
    CharacterSet.UPPERCASE -> R.string.set_uppercase
    CharacterSet.DIGITS -> R.string.set_digits
    CharacterSet.SYMBOLS -> R.string.set_symbols
}
