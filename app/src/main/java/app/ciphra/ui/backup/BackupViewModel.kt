package app.ciphra.ui.backup

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ciphra.R
import app.ciphra.backup.BackupService
import app.ciphra.backup.Documents
import app.ciphra.backup.InvalidBackupException
import app.ciphra.backup.RestoreSummary
import app.ciphra.backup.UnsupportedBackupVersionException
import app.ciphra.crypto.AuthenticationFailedException
import app.ciphra.crypto.wipe
import app.ciphra.storage.CorruptVaultException
import app.ciphra.storage.VaultLockedException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * O seletor de arquivos tira o app da frente e o cofre pode bloquear. Por isso, o que atravessa essa
 * etapa nunca é secreto: na exportação, o arquivo já cifrado; na restauração, só o endereço do arquivo.
 */
class BackupViewModel(
    private val service: BackupService,
    private val documents: Documents,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    var busy by mutableStateOf(false)
        private set

    @get:StringRes
    var message by mutableStateOf<Int?>(null)
        private set
    var restored by mutableStateOf<RestoreSummary?>(null)
        private set

    /** Pede à tela que abra o seletor de destino uma única vez. */
    var chooseDestination by mutableStateOf(false)
        private set

    /** Backup escolhido, à espera da senha. */
    var pendingRestore by mutableStateOf<String?>(null)
        private set

    private var encrypted: ByteArray? = null

    fun clearMessages() {
        message = null
        restored = null
    }

    fun show(@StringRes text: Int) {
        message = text
    }

    /** Fica com [password] e a zera. */
    fun prepareExport(password: CharArray) = run(password) {
        encrypted = withContext(worker) { service.export(password) }
        chooseDestination = true
    }

    fun destinationOpened() {
        chooseDestination = false
    }

    fun exportTo(uri: String?) {
        val file = encrypted
        encrypted = null
        if (uri == null) return
        // O sistema encerrou o app durante a escolha: o arquivo criado está vazio.
        if (file == null) return show(R.string.error_backup_write)
        run(CharArray(0)) {
            try {
                withContext(worker) { documents.write(uri, file) }
                message = R.string.backup_done
            } catch (_: IOException) {
                message = R.string.error_backup_write
            }
        }
    }

    fun restoreFrom(uri: String?) {
        clearMessages()
        pendingRestore = uri
    }

    /** Fica com [password] e a zera. */
    fun restore(password: CharArray) {
        val uri = pendingRestore ?: return password.wipe()
        run(password) {
            restored = withContext(worker) {
                val file = try {
                    documents.read(uri)
                } catch (e: InvalidBackupException) {
                    throw e
                } catch (_: IOException) {
                    message = R.string.error_backup_read
                    return@withContext null
                }
                service.restore(file, password)
            }
            if (restored != null) pendingRestore = null
        }
    }

    private fun run(password: CharArray, block: suspend () -> Unit) {
        if (busy) return password.wipe()
        busy = true
        clearMessages()
        viewModelScope.launch {
            try {
                block()
            } catch (_: VaultLockedException) {
                // A tela de desbloqueio já assumiu; basta repetir depois.
                message = R.string.error_backup_locked
            } catch (_: AuthenticationFailedException) {
                message = R.string.error_backup_password
            } catch (_: UnsupportedBackupVersionException) {
                message = R.string.error_backup_version
            } catch (_: InvalidBackupException) {
                message = R.string.error_backup_invalid
            } catch (_: CorruptVaultException) {
                message = R.string.error_backup_invalid
            } catch (_: IOException) {
                message = R.string.error_storage
            } catch (_: IllegalArgumentException) {
                message = R.string.error_backup_password
            } catch (_: OutOfMemoryError) {
                message = R.string.error_backup_memory
            } finally {
                password.wipe()
                busy = false
            }
        }
    }
}
