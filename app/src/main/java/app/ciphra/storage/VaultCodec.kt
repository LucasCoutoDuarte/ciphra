package app.ciphra.storage

import app.ciphra.crypto.KEY_BYTES
import app.ciphra.crypto.KdfParams
import app.ciphra.crypto.NONCE_BYTES
import app.ciphra.crypto.Sealed
import app.ciphra.crypto.TAG_BYTES
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.util.UUID

/** O arquivo não é um cofre válido ou foi danificado. */
class CorruptVaultException(message: String) : IOException(message)

/** O cofre foi criado por uma versão mais nova do app. */
class UnsupportedVaultVersionException(version: Int) : IOException("Versão de cofre não suportada: $version")

class VaultHeader(val vaultId: UUID, val kdf: KdfParams, val salt: ByteArray, val wrappedDek: Sealed)

class EncryptedRecord(val id: UUID, val version: Long, val content: Sealed)

/** [sealedPart] são todos os bytes cobertos pelo selo. */
class VaultFile(
    val header: VaultHeader,
    val generation: Long,
    val records: List<EncryptedRecord>,
    val sealedPart: ByteArray,
    val seal: Sealed,
)

/** Formato v1, descrito na seção 5 de docs/ARQUITETURA.md. */
object VaultCodec {
    const val SALT_BYTES = 16
    const val MAX_FILE_BYTES = 64L * 1024 * 1024

    private const val MAGIC = 0x43504856 // "CPHV"
    private const val FORMAT_VERSION = 1
    private const val KDF_ARGON2ID = 1
    private const val WRAPPED_DEK_BYTES = KEY_BYTES + TAG_BYTES
    private const val SEAL_BYTES = 32 + TAG_BYTES
    private const val MIN_RECORD_BYTES = 16 + 8 + NONCE_BYTES + 4 + TAG_BYTES

    fun dekAad(vaultId: UUID, kdf: KdfParams, salt: ByteArray): ByteArray = bytes {
        writeBytes("ciphra/dek/v1")
        writePrefix(vaultId, kdf, salt)
    }

    fun recordAad(vaultId: UUID, recordId: UUID, version: Long): ByteArray = bytes {
        writeBytes("ciphra/rec/v1")
        writeUuid(vaultId)
        writeUuid(recordId)
        writeLong(version)
    }

    fun sealAad(vaultId: UUID, generation: Long): ByteArray = bytes {
        writeBytes("ciphra/seal/v1")
        writeUuid(vaultId)
        writeLong(generation)
    }

    fun biometricAad(vaultId: UUID): ByteArray = bytes {
        writeBytes("ciphra/bio/v1")
        writeUuid(vaultId)
    }

    fun encodeSealedPart(header: VaultHeader, generation: Long, records: Collection<EncryptedRecord>): ByteArray =
        bytes {
            writePrefix(header.vaultId, header.kdf, header.salt)
            write(header.wrappedDek.nonce)
            write(header.wrappedDek.ciphertext)
            writeLong(generation)
            writeInt(records.size)
            for (record in records) {
                writeUuid(record.id)
                writeLong(record.version)
                write(record.content.nonce)
                writeInt(record.content.ciphertext.size)
                write(record.content.ciphertext)
            }
        }

    fun appendSeal(sealedPart: ByteArray, seal: Sealed): ByteArray = sealedPart + seal.nonce + seal.ciphertext

    fun decode(file: ByteArray): VaultFile {
        val input = ByteBuffer.wrap(file)
        try {
            if (input.int != MAGIC) throw CorruptVaultException("Não é um cofre do Ciphra")
            val version = input.short.toInt() and 0xFFFF
            if (version != FORMAT_VERSION) throw UnsupportedVaultVersionException(version)
            val vaultId = input.uuid()
            if (input.get().toInt() != KDF_ARGON2ID) throw CorruptVaultException("KDF desconhecido")
            val kdf = KdfParams(input.int, input.int, input.get().toInt())
            if (!kdf.isAcceptable) throw CorruptVaultException("Parâmetros do KDF fora dos limites")
            val salt = input.take(SALT_BYTES)
            val wrappedDek = Sealed(input.take(NONCE_BYTES), input.take(WRAPPED_DEK_BYTES))
            val generation = input.long
            val count = input.int
            // Confere antes de alocar: um número falso não pode esgotar a memória.
            if (count < 0 || count > input.remaining() / MIN_RECORD_BYTES) {
                throw CorruptVaultException("Quantidade de registros inválida")
            }
            val records = List(count) {
                val id = input.uuid()
                val recordVersion = input.long
                val nonce = input.take(NONCE_BYTES)
                val size = input.int
                if (size < TAG_BYTES) throw CorruptVaultException("Tamanho de registro inválido")
                EncryptedRecord(id, recordVersion, Sealed(nonce, input.take(size)))
            }
            val sealedPart = file.copyOf(input.position())
            val seal = Sealed(input.take(NONCE_BYTES), input.take(SEAL_BYTES))
            if (input.hasRemaining()) throw CorruptVaultException("Dados sobrando no fim do arquivo")
            return VaultFile(VaultHeader(vaultId, kdf, salt, wrappedDek), generation, records, sealedPart, seal)
        } catch (_: BufferUnderflowException) {
            throw CorruptVaultException("Arquivo truncado")
        }
    }

    private fun DataOutputStream.writePrefix(vaultId: UUID, kdf: KdfParams, salt: ByteArray) {
        writeInt(MAGIC)
        writeShort(FORMAT_VERSION)
        writeUuid(vaultId)
        writeByte(KDF_ARGON2ID)
        writeInt(kdf.memoryKiB)
        writeInt(kdf.iterations)
        writeByte(kdf.parallelism)
        write(salt)
    }

    private fun DataOutputStream.writeUuid(id: UUID) {
        writeLong(id.mostSignificantBits)
        writeLong(id.leastSignificantBits)
    }

    private inline fun bytes(block: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()

    private fun ByteBuffer.uuid() = UUID(long, long)

    private fun ByteBuffer.take(size: Int): ByteArray {
        if (size > remaining()) throw BufferUnderflowException()
        return ByteArray(size).also { get(it) }
    }
}
