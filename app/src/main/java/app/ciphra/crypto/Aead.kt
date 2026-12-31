package app.ciphra.crypto

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

const val KEY_BYTES = 32
const val NONCE_BYTES = 12
const val TAG_BYTES = 16

/** Chave errada ou dado adulterado. Os dois casos são indistinguíveis de propósito. */
class AuthenticationFailedException : GeneralSecurityException("Falha de autenticação")

class Sealed(val nonce: ByteArray, val ciphertext: ByteArray)

/** AES-256-GCM. O nonce é sempre gerado aqui; quem chama não tem como fornecer um. */
class Aead(private val random: SecureRandom) {

    fun encrypt(key: ByteArray, plaintext: ByteArray, aad: ByteArray): Sealed = encrypt(key, plaintext) { aad }

    /** Para formatos cujo AAD inclui o próprio nonce. */
    fun encrypt(key: ByteArray, plaintext: ByteArray, aadFor: (nonce: ByteArray) -> ByteArray): Sealed {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        return Sealed(nonce, cipher(Cipher.ENCRYPT_MODE, key, nonce, aadFor(nonce)).doFinal(plaintext))
    }

    fun decrypt(key: ByteArray, sealed: Sealed, aad: ByteArray): ByteArray {
        if (sealed.nonce.size != NONCE_BYTES || sealed.ciphertext.size < TAG_BYTES) {
            throw AuthenticationFailedException()
        }
        return try {
            cipher(Cipher.DECRYPT_MODE, key, sealed.nonce, aad).doFinal(sealed.ciphertext)
        } catch (_: BadPaddingException) {
            throw AuthenticationFailedException()
        }
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray): Cipher {
        require(key.size == KEY_BYTES) { "A chave deve ter 256 bits" }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
            updateAAD(aad)
        }
    }
}
