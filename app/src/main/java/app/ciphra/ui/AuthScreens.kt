package app.ciphra.ui

import android.app.Activity
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import app.ciphra.CiphraApp
import app.ciphra.R
import app.ciphra.crypto.wipe
import app.ciphra.session.SessionStatus
import app.ciphra.session.Settings
import app.ciphra.ui.vault.VaultHome
import java.security.GeneralSecurityException
import java.security.ProviderException

@Composable
fun CiphraRoot(app: CiphraApp) {
    MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            val status by app.session.status.collectAsState()
            val viewModel = viewModel { AuthViewModel(app.session) }
            when (status) {
                SessionStatus.NO_VAULT -> CreateVaultScreen(viewModel)
                SessionStatus.LOCKED -> UnlockScreen(app, viewModel)
                SessionStatus.UNLOCKED -> VaultHome(app, viewModel)
            }
        }
    }
}

@Composable
private fun CreateVaultScreen(viewModel: AuthViewModel) = ScreenColumn {
    val password = rememberSecretField()
    val confirmation = rememberSecretField()

    Text(stringResource(R.string.create_title), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.create_warning))
    val valid = newPasswordFields(password, confirmation, R.string.master_password, R.string.confirm_password)
    viewModel.message?.let { ErrorText(stringResource(it)) }
    Button(
        onClick = {
            confirmation.erase()
            viewModel.create(password.takeChars())
        },
        enabled = !viewModel.busy && valid,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.create_action)) }
    if (viewModel.busy) CircularProgressIndicator()
}

/** Senha nova com medidor e confirmação. Devolve true quando pode ser usada. */
@Composable
internal fun newPasswordFields(
    password: TextFieldState,
    confirmation: TextFieldState,
    @StringRes label: Int,
    @StringRes confirmationLabel: Int,
): Boolean {
    val strength by remember { derivedStateOf { password.withChars(PasswordStrengthMeter::estimate) } }
    val matches by remember { derivedStateOf { password.text.contentEquals(confirmation.text) } }

    SecretField(password, label, ImeAction.Next)
    if (password.text.isNotEmpty()) {
        LinearProgressIndicator(
            progress = { (strength.bits / 100).coerceIn(0.0, 1.0).toFloat() },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(strength.level.label()), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (!strength.acceptableAsMaster) Text(stringResource(R.string.create_requirement))
    }
    SecretField(confirmation, confirmationLabel, ImeAction.Done)
    if (confirmation.text.isNotEmpty() && !matches) ErrorText(stringResource(R.string.error_mismatch))
    return matches && strength.acceptableAsMaster
}

@Composable
private fun UnlockScreen(app: CiphraApp, viewModel: AuthViewModel) = ScreenColumn {
    val password = rememberSecretField()
    val activity = LocalActivity.current
    val biometricEnabled by app.session.biometricEnabled.collectAsState()
    val waiting = viewModel.waitSeconds > 0
    val canSubmit = !viewModel.busy && !waiting && password.text.isNotEmpty()
    val submit = { if (canSubmit) viewModel.unlock(password.takeChars()) }

    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
    SecretField(password, R.string.master_password, ImeAction.Done, onDone = submit)
    viewModel.message?.let { ErrorText(stringResource(it)) }
    if (waiting) {
        val seconds = viewModel.waitSeconds.toInt()
        ErrorText(pluralStringResource(R.plurals.wait_seconds, seconds, seconds))
    }
    Button(onClick = submit, enabled = canSubmit, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.unlock_action))
    }
    if (biometricEnabled && activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        OutlinedButton(
            onClick = { unlockWithBiometrics(app, activity, viewModel) },
            enabled = !viewModel.busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.unlock_biometric)) }
    }
    if (viewModel.busy) CircularProgressIndicator()
}


@Composable
internal fun SettingsContent(app: CiphraApp, viewModel: AuthViewModel) {
    val activity = LocalActivity.current
    val biometricEnabled by app.session.biometricEnabled.collectAsState()
    val biometricAvailable = remember { app.biometricKey.isAvailable() }
    var timeout by remember { mutableIntStateOf(app.settings.lockTimeoutSeconds) }

    Text(stringResource(R.string.lock_timeout), style = MaterialTheme.typography.titleMedium)
    for (seconds in Settings.TIMEOUT_OPTIONS) {
        Row(
            Modifier.fillMaxWidth().selectable(selected = timeout == seconds, role = Role.RadioButton) {
                app.settings.lockTimeoutSeconds = seconds
                timeout = seconds
            }.padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = timeout == seconds, onClick = null)
            Text(
                if (seconds == 0) {
                    stringResource(R.string.timeout_immediately)
                } else {
                    pluralStringResource(R.plurals.timeout_seconds, seconds, seconds)
                },
            )
        }
    }
    if (activity != null && biometricAvailable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Row(
            Modifier.fillMaxWidth().toggleable(biometricEnabled, role = Role.Switch) { enable ->
                if (enable) enableBiometrics(app, activity, viewModel) else app.session.disableBiometrics()
            }.padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.unlock_biometric), Modifier.weight(1f))
            Switch(checked = biometricEnabled, onCheckedChange = null)
        }
    }
    viewModel.message?.let { ErrorText(stringResource(it)) }
}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
private fun enableBiometrics(app: CiphraApp, activity: Activity, viewModel: AuthViewModel) {
    val fail = { viewModel.show(R.string.error_biometric_enable) }
    viewModel.show(null)
    val cipher = try {
        app.biometricKey.newEncryptCipher()
    } catch (_: GeneralSecurityException) {
        return fail()
    } catch (_: ProviderException) {
        return fail()
    }
    authenticate(
        activity,
        cipher,
        onSuccess = { if (!app.session.enableBiometrics(it)) fail() },
        onFailure = { fail() },
    )
}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
private fun unlockWithBiometrics(app: CiphraApp, activity: Activity, viewModel: AuthViewModel) {
    val cipher = try {
        app.session.biometricNonce()?.let(app.biometricKey::decryptCipher)
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
        null
    }
    if (cipher == null) {
        app.session.disableBiometrics()
        viewModel.show(R.string.error_biometric_invalid)
        return
    }
    viewModel.show(null)
    authenticate(
        activity,
        cipher,
        onSuccess = viewModel::unlockWithBiometrics,
        onFailure = { viewModel.show(R.string.error_biometric_failed) },
    )
}

@Composable
private fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp)
            .widthIn(max = 480.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

@Composable
internal fun SecretField(
    state: TextFieldState,
    @StringRes label: Int,
    imeAction: ImeAction,
    onDone: (() -> Unit)? = null,
) = OutlinedSecureTextField(
    state = state,
    label = { Text(stringResource(label)) },
    keyboardOptions = KeyboardOptions(
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Password,
        imeAction = imeAction,
    ),
    onKeyboardAction = onDone?.let { action -> KeyboardActionHandler { action() } },
    modifier = Modifier.fillMaxWidth(),
)

@Composable
internal fun ErrorText(text: String) = Text(
    text,
    color = MaterialTheme.colorScheme.error,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
)

/**
 * Não usa rememberTextFieldState: ele salvaria a senha no estado da Activity, fora do app.
 * O campo é apagado ao sair da tela e ao ir para segundo plano.
 */
@Composable
internal fun rememberSecretField(): TextFieldState {
    val state = remember { TextFieldState() }
    DisposableEffect(state) { onDispose { state.erase() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { state.erase() }
    return state
}

private fun TextFieldState.erase() {
    clearText()
}

internal fun TextFieldState.takeChars(): CharArray = CharArray(text.length) { text[it] }.also { erase() }

private inline fun <T> TextFieldState.withChars(block: (CharArray) -> T): T {
    val chars = CharArray(text.length) { text[it] }
    return try {
        block(chars)
    } finally {
        chars.wipe()
    }
}

@StringRes
private fun StrengthLevel.label(): Int = when (this) {
    StrengthLevel.WEAK -> R.string.strength_weak
    StrengthLevel.FAIR -> R.string.strength_fair
    StrengthLevel.GOOD -> R.string.strength_good
    StrengthLevel.STRONG -> R.string.strength_strong
}
