package app.ciphra.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class CryptoTest {
    private val random = SecureRandom()
    private val aead = Aead(random)
    private val key = ByteArray(KEY_BYTES).also(random::nextBytes)
    private val aad = "contexto".toByteArray()
    private val message = "segredo".toByteArray()

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    @Test
    fun `argon2id reproduz o vetor da implementacao de referencia`() {
        val key = Argon2idKdf.derive("password".toByteArray(), "somesalt".toByteArray(), KdfParams(65_536, 2, 1))
        assertEquals("09316115d5cf24ed5a15a31a3ba326e5cf32edc24702987c02b6566f61913cf7", hex(key))
    }

    @Test
    fun `argon2id recusa parametros fora dos limites`() {
        val invalid = listOf(
            KdfParams(19_455, 2, 1), KdfParams(19_456, 1, 1), KdfParams(262_145, 2, 1),
            KdfParams(19_456, 11, 1), KdfParams(19_456, 2, 0), KdfParams(19_456, 2, 5), KdfParams(-1, -1, -1),
        )
        for (params in invalid) {
            assertThrows(IllegalArgumentException::class.java) { Argon2idKdf.derive(message, ByteArray(16), params) }
        }
    }

    @Test
    fun `calibragem fica no mais forte que cabe no tempo e nunca desce do minimo`() {
        assertEquals(KdfParams.DEFAULT, KdfParams.calibrate { 2_000 })
        assertEquals(KdfParams(47_104, 2, 1), KdfParams.calibrate { if (it.memoryKiB > 47_104) 2_001 else 500 })
        assertEquals(KdfParams.MINIMUM, KdfParams.calibrate { 60_000 })
        assertTrue(KdfParams.MINIMUM.isAcceptable)
    }

    @Test
    fun `cifra e decifra`() {
        assertArrayEquals(message, aead.decrypt(key, aead.encrypt(key, message, aad), aad))
        assertArrayEquals(ByteArray(0), aead.decrypt(key, aead.encrypt(key, ByteArray(0), aad), aad))
    }

    @Test
    fun `aes gcm reproduz o vetor do NIST`() {
        // Caso 14 da especificacao do GCM: chave, nonce e bloco de zeros.
        val sealed = Sealed(
            ByteArray(12),
            "cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919"
                .chunked(2).map { it.toInt(16).toByte() }.toByteArray(),
        )
        assertArrayEquals(ByteArray(16), aead.decrypt(ByteArray(32), sealed, ByteArray(0)))
    }

    @Test
    fun `rejeita qualquer bit alterado no ciphertext, no nonce ou no AAD`() {
        val sealed = aead.encrypt(key, message, aad)
        for (target in listOf(sealed.ciphertext, sealed.nonce, aad)) {
            for (bit in 0 until target.size * 8) {
                val mask = (1 shl (bit % 8)).toByte()
                target[bit / 8] = (target[bit / 8].toInt() xor mask.toInt()).toByte()
                assertThrows(AuthenticationFailedException::class.java) { aead.decrypt(key, sealed, aad) }
                target[bit / 8] = (target[bit / 8].toInt() xor mask.toInt()).toByte()
            }
        }
        assertArrayEquals(message, aead.decrypt(key, sealed, aad))
    }

    @Test
    fun `rejeita chave errada e ciphertext curto`() {
        val sealed = aead.encrypt(key, message, aad)
        assertThrows(AuthenticationFailedException::class.java) { aead.decrypt(ByteArray(KEY_BYTES), sealed, aad) }
        assertThrows(AuthenticationFailedException::class.java) {
            aead.decrypt(key, Sealed(sealed.nonce, ByteArray(TAG_BYTES - 1)), aad)
        }
        assertThrows(IllegalArgumentException::class.java) { aead.encrypt(ByteArray(16), message, aad) }
    }

    @Test
    fun `nonce nao se repete`() {
        val nonces = HashSet<String>()
        repeat(20_000) {
            val sealed = aead.encrypt(key, message, aad)
            assertEquals(NONCE_BYTES, sealed.nonce.size)
            assertTrue(nonces.add(hex(sealed.nonce)))
        }
    }

    @Test
    fun `senha em UTF-8 usa NFC e preserva a original`() {
        val composed = "s\u00e9nha".toCharArray()
        val decomposed = "se\u0301nha".toCharArray()
        assertArrayEquals(encodePassword(composed), encodePassword(decomposed))
        assertArrayEquals("s\u00e9nha".toByteArray(), encodePassword(composed))
        assertArrayEquals("abc123".toByteArray(), encodePassword("abc123".toCharArray()))
        assertArrayEquals("s\u00e9nha".toCharArray(), composed)
        assertArrayEquals("\uD83D\uDD12".toByteArray(), encodePassword("\uD83D\uDD12".toCharArray()))
    }

    @Test
    fun `senha com surrogate solto e recusada em vez de virar interrogacao`() {
        assertThrows(IllegalArgumentException::class.java) { encodePassword(charArrayOf('a', '\uD83D')) }
        assertThrows(IllegalArgumentException::class.java) { encodePassword(charArrayOf('\uD83D', 'a')) }
    }

    @Test
    fun `useAndWipe zera mesmo com erro`() {
        val ok = byteArrayOf(1, 2, 3)
        assertEquals(6, ok.useAndWipe { it.sum() })
        val failed = byteArrayOf(1, 2, 3)
        assertThrows(IllegalStateException::class.java) { failed.useAndWipe { error("falha") } }
        assertTrue((ok + failed).all { it == 0.toByte() })
        val chars = "abc".toCharArray().also { it.wipe() }
        assertFalse(chars.any { it != '\u0000' })
    }
}
