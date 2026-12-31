package app.ciphra.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ciphra.R
import app.ciphra.crypto.Argon2idKdf
import app.ciphra.crypto.KdfParams
import app.ciphra.crypto.wipe
import app.ciphra.session.UnlockResult
import app.ciphra.session.VaultSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.crypto.Cipher

class AuthViewModel(
    private val session: VaultSession,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    private val calibrate: () -> KdfParams = ::calibrateOnDevice,
) : ViewModel() {

    var busy by mutableStateOf(false)
        private set

    @get:StringRes
    var message by mutableStateOf<Int?>(null)
        private set

    var waitSeconds by mutableLongStateOf(0)
        private set

    private var countdown: Job? = null

    init {
        refreshWait()
    }

    /** Fica com [password] e a zera. */
    fun create(password: CharArray) = run(password) { session.create(password, calibrate()) }

    /** Fica com [password] e a zera. */
    fun unlock(password: CharArray) = run(password) { session.unlock(password) }

    fun unlockWithBiometrics(cipher: Cipher) = run(CharArray(0)) { session.unlockWithBiometrics(cipher) }

    fun show(@StringRes text: Int?) {
        message = text
    }

    private fun run(password: CharArray, action: () -> UnlockResult) {
        if (busy) return password.wipe()
        busy = true
        message = null
        viewModelScope.launch {
            try {
                message = text(withContext(worker) { action() })
            } finally {
                password.wipe()
                busy = false
            }
            refreshWait()
        }
    }

    private fun refreshWait() {
        countdown?.cancel()
        countdown = viewModelScope.launch {
            while (true) {
                val millis = try {
                    withContext(worker) { session.remainingWaitMillis() }
                } catch (_: IOException) {
                    message = R.string.error_storage
                    0
                }
                waitSeconds = (millis + 999) / 1_000
                if (millis <= 0) break
                delay(millis.coerceAtMost(1_000))
            }
        }
    }

    private fun text(result: UnlockResult): Int? = when (result) {
        UnlockResult.Success, UnlockResult.MustWait, UnlockResult.Interrupted -> null
        UnlockResult.WrongPassword -> R.string.error_wrong_password
        UnlockResult.Corrupt -> R.string.error_corrupt
        UnlockResult.UnsupportedVersion -> R.string.error_version
        UnlockResult.StorageError -> R.string.error_storage
        UnlockResult.BiometricsInvalid -> R.string.error_biometric_invalid
    }
}

private fun calibrateOnDevice(): KdfParams {
    fun measure(params: KdfParams): Long = try {
        val start = System.nanoTime()
        Argon2idKdf.derive(ByteArray(16), ByteArray(16), params).wipe()
        (System.nanoTime() - start) / 1_000_000
    } catch (_: OutOfMemoryError) {
        Long.MAX_VALUE
    }
    // A primeira execução ainda não foi otimizada pelo Android e pareceria lenta demais.
    measure(KdfParams.MINIMUM)
    return KdfParams.calibrate(::measure)
}
