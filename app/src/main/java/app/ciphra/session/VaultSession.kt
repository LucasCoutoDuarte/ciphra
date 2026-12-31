package app.ciphra.session

import app.ciphra.crypto.AuthenticationFailedException
import app.ciphra.crypto.KdfParams
import app.ciphra.crypto.wipe
import app.ciphra.storage.CorruptVaultException
import app.ciphra.storage.UnlockThrottle
import app.ciphra.storage.UnsupportedVaultVersionException
import app.ciphra.storage.VaultCodec
import app.ciphra.storage.VaultLockedException
import app.ciphra.storage.VaultStore
import app.ciphra.storage.WrappedKeyFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.Cipher

enum class SessionStatus { NO_VAULT, LOCKED, UNLOCKED }

sealed interface UnlockResult {
    data object Success : UnlockResult
    data object WrongPassword : UnlockResult
    data object MustWait : UnlockResult
    data object Corrupt : UnlockResult
    data object UnsupportedVersion : UnlockResult
    data object StorageError : UnlockResult

    /** A biometria foi desativada; é preciso usar a senha mestra. */
    data object BiometricsInvalid : UnlockResult

    /** O app foi bloqueado enquanto a senha era verificada. */
    data object Interrupted : UnlockResult
}

/** Único dono do cofre aberto. Bloquear significa zerar a DEK. */
class VaultSession(
    private val store: VaultStore,
    private val throttle: UnlockThrottle,
    private val biometricFile: WrappedKeyFile,
    private val tasks: DelayedTasks,
    private val elapsedMillis: () -> Long,
    private val timeoutMillis: () -> Long,
    private val deleteBiometricKey: () -> Unit,
) {
    private val lock = Any()
    private var vault: VaultStore.OpenVault? = null
    private var backgroundSince: Long? = null

    /** Muda a cada bloqueio, para descartar um desbloqueio que ainda estava em andamento. */
    private var epoch = 0

    private val mutableStatus = MutableStateFlow(closedStatus())
    val status: StateFlow<SessionStatus> = mutableStatus.asStateFlow()

    private val mutableBiometricEnabled = MutableStateFlow(biometricFile.exists)
    val biometricEnabled: StateFlow<Boolean> = mutableBiometricEnabled.asStateFlow()

    fun remainingWaitMillis(): Long = throttle.remainingMillis()

    /** Demora: chame fora da thread principal. Zera [password]. */
    fun create(password: CharArray, params: KdfParams): UnlockResult {
        val startEpoch = synchronized(lock) { epoch }
        return try {
            adopt(store.create(password, params), startEpoch)
        } catch (_: IOException) {
            UnlockResult.StorageError
        }
    }

    /** Demora: chame fora da thread principal. Zera [password]. */
    fun unlock(password: CharArray): UnlockResult {
        val startEpoch = synchronized(lock) { epoch }
        return try {
            if (!throttle.beginAttempt()) return UnlockResult.MustWait
            val opened = store.open(password)
            try {
                throttle.onSuccess()
            } catch (_: IOException) {
                // A senha está certa. O contador só fica maior do que deveria.
            }
            adopt(opened, startEpoch)
        } catch (e: Exception) {
            failure(e)
        } finally {
            password.wipe()
        }
    }

    /** [cipher] já foi liberado pela biometria. Devolve false se o cofre foi bloqueado nesse meio-tempo. */
    fun enableBiometrics(cipher: Cipher): Boolean {
        val done = try {
            synchronized(lock) { vault?.wrapDek(cipher) }?.let(biometricFile::write) != null
        } catch (_: IOException) {
            false
        } catch (_: GeneralSecurityException) {
            false
        }
        if (done) mutableBiometricEnabled.value = true else disableBiometrics()
        return done
    }

    fun disableBiometrics() {
        biometricFile.delete()
        deleteBiometricKey()
        mutableBiometricEnabled.value = false
    }

    /** Nonce necessário para preparar o Cipher, ou null se o arquivo não puder ser usado. */
    fun biometricNonce(): ByteArray? = try {
        biometricFile.read().nonce
    } catch (_: IOException) {
        null
    }

    /** Não conta como tentativa de senha: o sistema já limita as tentativas de biometria. */
    fun unlockWithBiometrics(cipher: Cipher): UnlockResult {
        val startEpoch = synchronized(lock) { epoch }
        return try {
            val opened = store.openWithDek { vaultId ->
                cipher.updateAAD(VaultCodec.biometricAad(vaultId))
                cipher.doFinal(biometricFile.read().ciphertext)
            }
            adopt(opened, startEpoch)
        } catch (_: GeneralSecurityException) {
            disableBiometrics()
            UnlockResult.BiometricsInvalid
        } catch (e: IOException) {
            failure(e)
        }
    }

    /** Lança [VaultLockedException] se o cofre estiver bloqueado ou for bloqueado durante [block]. */
    fun <T> withVault(block: (VaultStore.OpenVault) -> T): T {
        val open = synchronized(lock) { vault } ?: throw VaultLockedException()
        return block(open)
    }

    fun lock() = synchronized(lock) {
        epoch++
        vault?.close()
        vault = null
        mutableStatus.value = closedStatus()
    }

    fun onBackground() = synchronized(lock) {
        val timeout = timeoutMillis()
        backgroundSince = elapsedMillis()
        if (timeout <= 0) lock() else tasks.schedule(DelayedTask.LOCK, timeout)
    }

    /** Confere o tempo de novo, porque os temporizadores podem ter atrasado. */
    fun onForeground() = synchronized(lock) {
        lockIfExpired()
        backgroundSince = null
        tasks.cancel(DelayedTask.LOCK)
    }

    fun onTimer() = synchronized(lock) { lockIfExpired() }

    private fun lockIfExpired() {
        val since = backgroundSince ?: return
        if (elapsedMillis() - since >= timeoutMillis()) lock()
    }

    private fun adopt(opened: VaultStore.OpenVault, startEpoch: Int): UnlockResult = synchronized(lock) {
        if (epoch != startEpoch) {
            opened.close()
            mutableStatus.value = closedStatus()
            return UnlockResult.Interrupted
        }
        vault?.close()
        vault = opened
        mutableStatus.value = SessionStatus.UNLOCKED
        UnlockResult.Success
    }

    private fun failure(e: Exception): UnlockResult = when (e) {
        // IllegalArgumentException: a senha tem caracteres que nenhum cofre aceitaria.
        is AuthenticationFailedException, is IllegalArgumentException -> UnlockResult.WrongPassword
        is CorruptVaultException -> UnlockResult.Corrupt
        is UnsupportedVaultVersionException -> UnlockResult.UnsupportedVersion
        is IOException -> UnlockResult.StorageError
        else -> throw e
    }

    private fun closedStatus() = if (store.exists) SessionStatus.LOCKED else SessionStatus.NO_VAULT
}
