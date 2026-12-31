package app.ciphra.crypto

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.text.Normalizer

fun ByteArray.wipe() = fill(0)

fun CharArray.wipe() = fill('\u0000')

/** Usa o segredo e o zera ao final, mesmo em caso de erro. */
inline fun <T> ByteArray.useAndWipe(block: (ByteArray) -> T): T =
    try {
        block(this)
    } finally {
        wipe()
    }

/**
 * Converte a senha para UTF-8 em NFC. Não altera [password]; quem chama deve zerar o resultado.
 *
 * O normalizador da plataforma devolve uma String, que não pode ser zerada. Por isso ele só é
 * usado quando há caracteres fora do ASCII.
 */
fun encodePassword(password: CharArray): ByteArray {
    if (password.all { it.code < 0x80 }) return encodeUtf8(password)
    val normalized = Normalizer.normalize(CharBuffer.wrap(password), Normalizer.Form.NFC).toCharArray()
    return try {
        encodeUtf8(normalized)
    } finally {
        normalized.wipe()
    }
}

/** Não altera [chars]. Quem chama deve zerar o resultado. */
fun encodeUtf8(chars: CharArray): ByteArray {
    val buffer = ByteArray(chars.size * 3)
    return try {
        val out = ByteBuffer.wrap(buffer)
        val encoder = Charsets.UTF_8.newEncoder()
        val result = encoder.encode(CharBuffer.wrap(chars), out, true)
        // Um caractere inválido não pode virar "?", pois senhas diferentes ficariam iguais.
        if (result.isError) result.throwException()
        encoder.flush(out)
        buffer.copyOf(out.position())
    } catch (e: CharacterCodingException) {
        throw IllegalArgumentException("Texto com caracteres inválidos", e)
    } finally {
        buffer.wipe()
    }
}

/** Não altera [bytes]. Quem chama deve zerar o resultado. Lança CharacterCodingException se não for UTF-8. */
fun decodeUtf8(bytes: ByteBuffer): CharArray {
    val chars = CharArray(bytes.remaining())
    return try {
        val out = CharBuffer.wrap(chars)
        val decoder = Charsets.UTF_8.newDecoder()
        val result = decoder.decode(bytes, out, true)
        if (result.isError) result.throwException()
        decoder.flush(out)
        chars.copyOf(out.position())
    } finally {
        chars.wipe()
    }
}
