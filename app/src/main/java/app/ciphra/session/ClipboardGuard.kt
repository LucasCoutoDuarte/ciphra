package app.ciphra.session

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

interface SensitiveClipboard {
    fun put(text: CharArray)
    fun clear()
}

class AndroidSensitiveClipboard(context: Context) : SensitiveClipboard {
    private val manager = context.getSystemService(ClipboardManager::class.java)

    override fun put(text: CharArray) {
        // A área de transferência só aceita texto imutável; esta cópia não pode ser zerada.
        val clip = ClipData.newPlainText("", String(text))
        // A chave só tem efeito a partir do Android 13, mas é inofensiva antes.
        clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE_KEY, true) }
        manager.setPrimaryClip(clip)
    }

    override fun clear() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.clearPrimaryClip()
        } else {
            manager.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }

    private companion object {
        val SENSITIVE_KEY: String =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ClipDescription.EXTRA_IS_SENSITIVE
            } else {
                "android.content.extra.IS_SENSITIVE"
            }
    }
}

/**
 * Limpa a cópia 30 s depois. Em segundo plano o Android não deixa ler a área de transferência, então
 * a limpeza é incondicional e pode apagar algo que a pessoa copiou depois.
 */
class ClipboardGuard(
    private val clipboard: SensitiveClipboard,
    private val tasks: DelayedTasks,
    private val elapsedMillis: () -> Long,
) {
    private var copiedAt: Long? = null

    /** Não zera [text], que pertence a quem chama. */
    @Synchronized
    fun copy(text: CharArray) {
        clipboard.put(text)
        copiedAt = elapsedMillis()
        tasks.schedule(DelayedTask.CLEAR_CLIPBOARD, CLEAR_AFTER_MILLIS)
    }

    @Synchronized
    fun onTimer() {
        // Sem registro da cópia, o processo morreu e o alarme o trouxe de volta: ainda é preciso limpar.
        val at = copiedAt
        if (at != null && elapsedMillis() - at < CLEAR_AFTER_MILLIS) return
        copiedAt = null
        clipboard.clear()
    }

    companion object {
        const val CLEAR_AFTER_MILLIS = 30_000L
    }
}
