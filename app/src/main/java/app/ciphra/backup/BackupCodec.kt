package app.ciphra.backup

import app.ciphra.crypto.KdfParams
import app.ciphra.crypto.NONCE_BYTES
import app.ciphra.crypto.Sealed
import app.ciphra.crypto.TAG_BYTES
import app.ciphra.crypto.wipe
import java.io.IOException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.util.UUID

/** O arquivo não é um backup do Ciphra ou está incompleto. */
class InvalidBackupException(message: String) : IOException(message)

class UnsupportedBackupVersionException(version: Int) : IOException("Versão de backup não suportada: $version")

class BackupHeader(
    val backupId: UUID,
    val kdf: KdfParams,
    val salt: ByteArray,
    val nonce: ByteArray,
    val contentBytes: Long,
)

class BackupFile(val header: BackupHeader, val content: Sealed)

/** Formato v1, descrito na seção 7 de docs/ARQUITETURA.md. */
object BackupCodec {
    const val SALT_BYTES = 16
    const val MAX_FILE_BYTES = 64 * 1024 * 1024

    private const val MAGIC = 0x43504842 // "CPHB"
    private const val FORMAT_VERSION = 1
    private const val KDF_ARGON2ID = 1
    private const val HEADER_BYTES = 4 + 2 + 16 + 10 + SALT_BYTES + NONCE_BYTES + 8
    private val AAD_PREFIX = "ciphra/backup/v1".toByteArray(Charsets.US_ASCII)

    fun aad(header: BackupHeader): ByteArray = AAD_PREFIX + encodeHeader(header)

    fun encode(header: BackupHeader, ciphertext: ByteArray): ByteArray = encodeHeader(header) + ciphertext

    /** Confere tudo o que é possível sem a senha. */
    fun decode(file: ByteArray): BackupFile {
        val input = ByteBuffer.wrap(file)
        try {
            if (input.int != MAGIC) throw InvalidBackupException("Não é um backup do Ciphra")
            val version = input.short.toInt() and 0xFFFF
            if (version != FORMAT_VERSION) throw UnsupportedBackupVersionException(version)
            val backupId = UUID(input.long, input.long)
            if (input.get().toInt() != KDF_ARGON2ID) throw InvalidBackupException("KDF desconhecido")
            val kdf = KdfParams(input.int, input.int, input.get().toInt())
            if (!kdf.isAcceptable) throw InvalidBackupException("Parâmetros do KDF fora dos limites")
            val salt = ByteArray(SALT_BYTES).also(input::get)
            val nonce = ByteArray(NONCE_BYTES).also(input::get)
            val contentBytes = input.long
            if (contentBytes < TAG_BYTES || contentBytes != input.remaining().toLong()) {
                throw InvalidBackupException("Tamanho do backup não confere")
            }
            val ciphertext = ByteArray(input.remaining()).also(input::get)
            return BackupFile(BackupHeader(backupId, kdf, salt, nonce, contentBytes), Sealed(nonce, ciphertext))
        } catch (_: BufferUnderflowException) {
            throw InvalidBackupException("Backup truncado")
        }
    }

    /** Conteúdo em claro: quantidade (4) e, por registro, id (16), tamanho (4) e bytes. Deve ser zerado. */
    fun encodeRecords(records: Map<UUID, ByteArray>): ByteArray {
        val out = ByteBuffer.allocate(4 + records.values.sumOf { 16 + 4 + it.size })
        out.putInt(records.size)
        for ((id, content) in records) {
            out.putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).putInt(content.size).put(content)
        }
        return out.array()
    }

    /** Quem chama deve zerar cada valor. */
    fun decodeRecords(plaintext: ByteArray): Map<UUID, ByteArray> {
        val records = LinkedHashMap<UUID, ByteArray>()
        try {
            val input = ByteBuffer.wrap(plaintext)
            val count = input.int
            if (count < 0 || count > input.remaining() / 20) throw InvalidBackupException("Quantidade inválida")
            repeat(count) {
                val id = UUID(input.long, input.long)
                val size = input.int
                if (size < 0 || size > input.remaining()) throw InvalidBackupException("Tamanho de registro inválido")
                if (id in records) throw InvalidBackupException("Registro repetido")
                records[id] = ByteArray(size).also(input::get)
            }
            if (input.hasRemaining()) throw InvalidBackupException("Dados sobrando no backup")
            return records
        } catch (e: Exception) {
            records.values.forEach { it.wipe() }
            throw if (e is BufferUnderflowException) InvalidBackupException("Conteúdo truncado") else e
        }
    }

    private fun encodeHeader(header: BackupHeader): ByteArray = ByteBuffer.allocate(HEADER_BYTES)
        .putInt(MAGIC)
        .putShort(FORMAT_VERSION.toShort())
        .putLong(header.backupId.mostSignificantBits)
        .putLong(header.backupId.leastSignificantBits)
        .put(KDF_ARGON2ID.toByte())
        .putInt(header.kdf.memoryKiB)
        .putInt(header.kdf.iterations)
        .put(header.kdf.parallelism.toByte())
        .put(header.salt)
        .put(header.nonce)
        .putLong(header.contentBytes)
        .array()
}
