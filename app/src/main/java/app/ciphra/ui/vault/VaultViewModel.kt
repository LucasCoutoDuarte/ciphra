package app.ciphra.ui.vault

import androidx.annotation.StringRes
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ciphra.R
import app.ciphra.crypto.wipe
import app.ciphra.session.ClipboardGuard
import app.ciphra.session.SessionStatus
import app.ciphra.session.VaultSession
import app.ciphra.storage.CorruptVaultException
import app.ciphra.storage.VaultLockedException
import app.ciphra.vault.CharacterSet
import app.ciphra.vault.CredentialData
import app.ciphra.vault.CredentialSummary
import app.ciphra.vault.PasswordGenerator
import app.ciphra.vault.VaultRepository
import app.ciphra.vault.search
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.CharBuffer
import java.util.UUID

sealed interface VaultScreen {
    data object List : VaultScreen
    data object Settings : VaultScreen
    data object Backup : VaultScreen
    data class Detail(val item: CredentialSummary, val notes: String, val updatedAt: Long) : VaultScreen
    data class Edit(val id: UUID?) : VaultScreen
}

/** Fica no ViewModel para sobreviver à rotação da tela. Nunca vai para o estado salvo da Activity. */
class CredentialForm {
    val title = TextFieldState()
    val username = TextFieldState()
    val password = TextFieldState()
    val url = TextFieldState()
    val notes = TextFieldState()
    val category = TextFieldState()

    private val fields get() = listOf(title, username, password, url, notes, category)
    private var original = fingerprint()

    val changed: Boolean get() = original != fingerprint()

    fun fill(data: CredentialData?) {
        erase()
        if (data != null) {
            title.set(data.title)
            username.set(data.username)
            password.set(data.password)
            url.set(data.url)
            notes.set(data.notes)
            category.set(data.category)
        }
        original = fingerprint()
    }

    fun erase() = fields.forEach { it.clearText() }

    /** Sem toString: não cria cópias da senha só para comparar. */
    private fun fingerprint(): List<Int> = fields.map { it.text.fold(0) { hash, char -> 31 * hash + char.code } }
}

internal fun TextFieldState.set(chars: CharArray) = edit { replace(0, length, CharBuffer.wrap(chars)) }

private fun TextFieldState.copyChars() = CharArray(text.length) { text[it] }

class VaultViewModel(
    private val session: VaultSession,
    private val repository: VaultRepository,
    private val clipboard: ClipboardGuard,
    private val generator: PasswordGenerator = PasswordGenerator(),
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private var all by mutableStateOf(emptyList<CredentialSummary>())
    val query = TextFieldState()
    var category by mutableStateOf<String?>(null)
        private set

    val categories by derivedStateOf { all.map { it.category }.filter { it.isNotEmpty() }.distinct().sorted() }
    val items by derivedStateOf { all.search(query.text.toString(), category) }
    val isEmpty by derivedStateOf { all.isEmpty() }

    var screen by mutableStateOf<VaultScreen>(VaultScreen.List)
        private set
    val form = CredentialForm()

    /** Senha visível na tela de detalhes, ou null quando oculta. */
    var revealed by mutableStateOf<String?>(null)
        private set

    @get:StringRes
    var notice by mutableStateOf<Int?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    private var hideJob: Job? = null

    init {
        viewModelScope.launch {
            session.status.collect { status ->
            reset()
                if (status == SessionStatus.UNLOCKED) guarded { refresh() }
            }
        }
    }

    fun selectCategory(value: String?) {
        category = value
    }

    fun noticeShown() {
        notice = null
    }

    fun openList() {
        hidePassword()
        form.erase()
        screen = VaultScreen.List
    }

    fun openSettings() {
        screen = VaultScreen.Settings
    }

    fun openBackup() {
        screen = VaultScreen.Backup
    }

    fun reload() = launchSafely { refresh() }

    fun openDetail(id: UUID) = launchSafely { showDetail(id) }

    fun openEditor(id: UUID?) = launchSafely {
        val data = id?.let { withContext(worker) { repository.load(it) } }
        try {
            hidePassword()
            form.fill(data)
            screen = VaultScreen.Edit(id)
        } finally {
            data?.wipe()
        }
    }

    /** Sai da edição: volta aos detalhes do item existente ou à lista. */
    fun closeEditor() {
        if (busy) return
        val id = (screen as? VaultScreen.Edit)?.id
        form.erase()
        if (id == null) openList() else openDetail(id)
    }

    fun save() {
        val editing = screen as? VaultScreen.Edit ?: return
        if (form.title.text.isBlank()) {
            notice = R.string.error_title_required
            return
        }
        launchSafely {
            val id = withContext(worker) {
                repository.save(
                    editing.id,
                    form.title.copyChars(),
                    form.username.copyChars(),
                    form.password.copyChars(),
                    form.url.copyChars(),
                    form.notes.copyChars(),
                    form.category.text.trim().let { text -> CharArray(text.length) { text[it] } },
                )
            }
            // Só apaga o formulário depois que o disco confirmou.
            form.erase()
            refresh()
            showDetail(id)
        }
    }

    fun delete(id: UUID) = launchSafely {
        withContext(worker) { repository.delete(id) }
        openList()
        refresh()
    }

    fun togglePassword() {
        if (revealed != null) return hidePassword()
        val detail = screen as? VaultScreen.Detail ?: return
        launchSafely {
            revealed = withPassword(detail.item.id) { String(it) }
            hideJob?.cancel()
            hideJob = viewModelScope.launch {
                delay(REVEAL_MILLIS)
                revealed = null
            }
        }
    }

    fun hidePassword() {
        hideJob?.cancel()
        revealed = null
    }

    fun copyPassword(id: UUID) = launchSafely {
        withPassword(id) { clipboard.copy(it) }
        notice = R.string.notice_copied
    }

    fun copyUsername(item: CredentialSummary) {
        clipboard.copy(item.username.toCharArray())
        notice = R.string.notice_copied
    }

    fun generate(length: Int, sets: Set<CharacterSet>) {
        val password = generator.generate(length, sets)
        form.password.set(password)
        password.wipe()
    }

    private suspend fun showDetail(id: UUID) {
        val detail = withContext(worker) {
            val data = repository.load(id)
            try {
                VaultScreen.Detail(
                    CredentialSummary(
                        id, String(data.title), String(data.username), String(data.url), String(data.category),
                    ),
                    String(data.notes),
                    data.updatedAt,
                )
            } finally {
                data.wipe()
            }
        }
        hidePassword()
        screen = detail
    }

    private suspend fun <T> withPassword(id: UUID, block: (CharArray) -> T): T {
        val data = withContext(worker) { repository.load(id) }
        return try {
            block(data.password)
        } finally {
            data.wipe()
        }
    }

    private suspend fun refresh() {
        all = withContext(worker) { repository.list() }
        if (category !in categories) category = null
    }

    private fun reset() {
        openList()
        all = emptyList()
        category = null
        query.clearText()
        notice = null
    }

    private fun launchSafely(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                guarded(block)
            } finally {
                busy = false
            }
        }
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: VaultLockedException) {
            // Bloqueou no meio da operação: a tela de desbloqueio já assumiu.
            reset()
        } catch (_: CorruptVaultException) {
            notice = R.string.error_corrupt
        } catch (_: IOException) {
            notice = R.string.error_storage
        } catch (_: IllegalArgumentException) {
            notice = R.string.error_invalid_text
        }
        // Um resultado que chegou depois do bloqueio não pode ficar na memória.
        if (session.status.value != SessionStatus.UNLOCKED) reset()
    }

    companion object {
        const val REVEAL_MILLIS = 15_000L
    }
}
