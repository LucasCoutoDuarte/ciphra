package app.ciphra.storage

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Relógio que o usuário não consegue adiantar. */
interface BootClock {
    /** Milissegundos desde que o aparelho ligou. */
    fun elapsedMillis(): Long
    fun bootCount(): Int
}

class AndroidBootClock(private val context: Context) : BootClock {
    override fun elapsedMillis() = SystemClock.elapsedRealtime()
    override fun bootCount() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
}

/** Atraso progressivo e persistido entre tentativas de desbloqueio. */
class UnlockThrottle(file: File, private val clock: BootClock, ops: FileOps = DiskFileOps) {

    private class State(val failures: Int, val bootCount: Int, val elapsedMillis: Long)

    private val file = AtomicFile(file, ops)

    @Synchronized
    fun remainingMillis(): Long = remaining(load())

    /**
     * Registra a tentativa no disco antes de a senha ser testada, para que encerrar o app não a apague.
     * Devolve false, sem registrar, se ainda há espera. Se a gravação falhar, a exceção impede a tentativa.
     */
    @Synchronized
    fun beginAttempt(): Boolean {
        val state = load()
        if (remaining(state) > 0) return false
        save(state.failures.coerceAtMost(MAX_COUNT - 1) + 1)
        return true
    }

    @Synchronized
    fun onSuccess() {
        save(0)
    }

    private fun remaining(state: State): Long {
        val delay = delayMillis(state.failures)
        val now = clock.elapsedMillis()
        // Depois de reiniciar o aparelho, a espera recomeça a partir do momento em que ele ligou.
        val since = if (state.bootCount == clock.bootCount()) state.elapsedMillis else 0
        val waited = now - since
        return if (waited < 0) delay else (delay - waited).coerceAtLeast(0)
    }

    private fun load(): State {
        if (!file.exists) return State(0, clock.bootCount(), clock.elapsedMillis())
        val bytes = try {
            file.read(STATE_BYTES.toLong())
        } catch (_: IOException) {
            ByteArray(0)
        }
        if (bytes.size == STATE_BYTES) {
            val input = ByteBuffer.wrap(bytes)
            if (input.int == MAGIC) {
                val state = State(input.int, input.int, input.long)
                if (state.failures in 0..MAX_COUNT) return state
            }
        }
        // Estado ilegível não pode liberar tentativas: aplica a primeira espera a partir de agora.
        return save(FREE_ATTEMPTS + 1)
    }

    private fun save(failures: Int): State {
        val state = State(failures, clock.bootCount(), clock.elapsedMillis())
        file.write(
            ByteBuffer.allocate(STATE_BYTES)
                .putInt(MAGIC).putInt(state.failures).putInt(state.bootCount).putLong(state.elapsedMillis)
                .array(),
        )
        return state
    }

    companion object {
        private const val MAGIC = 0x43504854 // "CPHT"
        private const val STATE_BYTES = 20
        private const val FREE_ATTEMPTS = 4
        private const val MAX_COUNT = 1_000
        private const val FIRST_DELAY_MILLIS = 30_000L
        private const val MAX_DELAY_MILLIS = 3_600_000L

        fun delayMillis(failures: Int): Long {
            if (failures <= FREE_ATTEMPTS) return 0
            val doublings = (failures - FREE_ATTEMPTS - 1).coerceAtMost(7)
            return (FIRST_DELAY_MILLIS shl doublings).coerceAtMost(MAX_DELAY_MILLIS)
        }
    }
}
