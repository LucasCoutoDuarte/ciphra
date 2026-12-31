package app.ciphra.session

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import androidx.annotation.RequiresApi
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Chave AES do AndroidKeyStore que só funciona após uma biometria forte, a cada uso. */
class BiometricKey(private val context: Context) {

    fun isAvailable(): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
            context.getSystemService(BiometricManager::class.java)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        // Antes do Android 11 não há consulta por biometria forte; criar a chave falha se não houver.
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        else -> false
    }

    /** Cria uma chave nova, substituindo a anterior. */
    @RequiresApi(Build.VERSION_CODES.P)
    fun newEncryptCipher(): Cipher {
        val hasStrongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        val key = try {
            generate(strongBox = hasStrongBox)
        } catch (_: StrongBoxUnavailableException) {
            generate(strongBox = false)
        }
        return Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
    }

    /** Lança [GeneralSecurityException] se a chave sumiu ou foi invalidada por uma nova digital. */
    fun decryptCipher(nonce: ByteArray): Cipher {
        val key = keyStore().getKey(ALIAS, null) as? SecretKey
            ?: throw GeneralSecurityException("Chave biométrica inexistente")
        return Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        }
    }

    fun delete() = keyStore().deleteEntry(ALIAS)

    @RequiresApi(Build.VERSION_CODES.P)
    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .setIsStrongBoxBacked(strongBox)
        // Antes do Android 11, o padrão já exige biometria a cada uso.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            .apply { init(spec.build()) }
            .generateKey()
    }

    private fun keyStore() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "ciphra.biometric"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
