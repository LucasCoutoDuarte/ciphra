package app.ciphra.ui

import android.app.Activity
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import app.ciphra.R
import javax.crypto.Cipher

/** Mostra o diálogo do sistema. [onSuccess] recebe o Cipher liberado; [onFailure] não recebe cancelamentos. */
@RequiresApi(Build.VERSION_CODES.P)
fun authenticate(activity: Activity, cipher: Cipher, onSuccess: (Cipher) -> Unit, onFailure: (CharSequence) -> Unit) {
    val executor = activity.mainExecutor
    val prompt = BiometricPrompt.Builder(activity)
        .setTitle(activity.getString(R.string.biometric_title))
        .setNegativeButton(activity.getString(R.string.biometric_use_password), executor) { _, _ -> }
        .build()
    val callback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            result.cryptoObject?.cipher?.let(onSuccess)
        }

        override fun onAuthenticationError(errorCode: Int, message: CharSequence) {
            val cancelled = errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
            if (!cancelled) onFailure(message)
        }
    }
    prompt.authenticate(BiometricPrompt.CryptoObject(cipher), CancellationSignal(), executor, callback)
}
