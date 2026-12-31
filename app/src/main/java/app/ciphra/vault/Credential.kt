package app.ciphra.vault

import app.ciphra.crypto.decodeUtf8
import app.ciphra.crypto.encodeUtf8
import app.ciphra.crypto.wipe
import app.ciphra.storage.CorruptVaultException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.text.Normalizer
import java.util.UUID

/** Conteúdo completo e decifrado. Quem recebe deve chamar [wipe] assim que terminar. */
class CredentialData(
    val title: CharArray,
    val username: CharArray,
    val password: CharArray,
    val url: CharArray,
    val notes: CharArray,
    val category: CharArray,
    val createdAt: Long,
    val updatedAt: Long,
) {
    internal val fields get() = listOf(title, username, password, url, notes, category)

    fun wipe() = fields.forEach { it.wipe() }
}

/**
 * O que a lista e a busca precisam. Senha e notas ficam de fora e só são decifradas ao abrir o item.
 * Estes textos são String, exigida pela interface, e somem da memória só com o coletor de lixo.
 */
data class CredentialSummary(
    val id: UUID,
    val title: String,
    val username: String,
    val url: String,
    val category: String,
)

/** Conteúdo v1 de um registro, descrito na seção 5 de docs/ARQUITETURA.md. */
object CredentialCodec {
    private const val VERSION = 1
    private const val HEADER_BYTES = 2 + 8 + 8

    /** Quem chama deve zerar o resultado. */
    fun encode(data: CredentialData): ByteArray {
        val encoded = mutableListOf<ByteArray>()
        try {
            data.fields.mapTo(encoded, ::encodeUtf8)
            val out = ByteBuffer.allocate(HEADER_BYTES + encoded.sumOf { 4 + it.size })
            out.putShort(VERSION.toShort()).putLong(data.createdAt).putLong(data.updatedAt)
            for (field in encoded) out.putInt(field.size).put(field)
            return out.array()
        } finally {
            encoded.forEach { it.wipe() }
        }
    }

    fun decode(bytes: ByteArray): CredentialData {
        val fields = mutableListOf<CharArray>()
        try {
            val input = ByteBuffer.wrap(bytes)
            if (input.short.toInt() != VERSION) throw CorruptVaultException("Versão de registro desconhecida")
            val createdAt = input.long
            val updatedAt = input.long
            repeat(6) {
                val size = input.int
                if (size < 0 || size > input.remaining()) throw CorruptVaultException("Campo com tamanho inválido")
                val field = input.duplicate()
                field.limit(field.position() + size)
                fields += decodeUtf8(field)
                input.position(input.position() + size)
            }
            if (input.hasRemaining()) throw CorruptVaultException("Dados sobrando no registro")
            return CredentialData(
                fields[0], fields[1], fields[2], fields[3], fields[4], fields[5], createdAt, updatedAt,
            )
        } catch (e: Exception) {
            fields.forEach { it.wipe() }
            throw when (e) {
                is BufferUnderflowException, is CharacterCodingException -> CorruptVaultException("Registro inválido")
                else -> e
            }
        }
    }
}

/** Todas as palavras de [query] precisam aparecer. Ignora acentos e maiúsculas. */
fun List<CredentialSummary>.search(query: String, category: String?): List<CredentialSummary> {
    val words = fold(query).split(' ').filter { it.isNotEmpty() }
    return filter { item ->
        (category == null || item.category == category) &&
            (words.isEmpty() || fold("${item.title}\n${item.username}\n${item.url}\n${item.category}").let { text ->
                words.all { it in text }
            })
    }
}

private val ACCENTS = Regex("\\p{Mn}+")

internal fun fold(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()
