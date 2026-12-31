package app.ciphra.storage

import app.ciphra.crypto.Aead
import app.ciphra.crypto.Argon2idKdf
import app.ciphra.crypto.AuthenticationFailedException
import app.ciphra.crypto.KEY_BYTES
import app.ciphra.crypto.Kdf
import app.ciphra.crypto.KdfParams
import app.ciphra.crypto.Sealed
import app.ciphra.crypto.encodePassword
import app.ciphra.crypto.useAndWipe
import app.ciphra.crypto.wipe
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher

class VaultLockedException : IllegalStateException("O cofre está bloqueado")

/** Cria e abre o cofre. As senhas recebidas são sempre zeradas, com sucesso ou erro. */
class VaultStore(
    file: File,
    private val kdf: Kdf = Argon2idKdf,
    private val random: SecureRandom = SecureRandom(),
    ops: FileOps = DiskFileOps,
) {
    private val file = AtomicFile(file, ops)
    private val aead = Aead(random)

    val exists: Boolean get() = file.exists

    fun create(password: CharArray, params: KdfParams = KdfParams.DEFAULT): OpenVault {
        var dek: ByteArray? = null
        try {
            check(!exists) { "Já existe um cofre neste aparelho" }
            dek = ByteArray(KEY_BYTES).also(random::nextBytes)
            val vault = OpenVault(wrap(randomId(), dek, password, params), dek, 0, emptyMap())
            vault.save(vault.header, emptyMap())
            return vault
        } catch (e: Throwable) {
            dek?.wipe()
            throw e
        } finally {
            password.wipe()
        }
    }

    /** Lança [AuthenticationFailedException] para senha errada e [CorruptVaultException] para dano. */
    fun open(password: CharArray): OpenVault =
        try {
            openWith { unwrap(it, password) }
        } finally {
            password.wipe()
        }

    /** Abre com a DEK liberada pela biometria. A DEK passa a pertencer ao cofre. */
    fun openWithDek(dekFor: (vaultId: UUID) -> ByteArray): OpenVault = openWith { dekFor(it.vaultId) }

    private fun openWith(dekFor: (VaultHeader) -> ByteArray): OpenVault {
        var dek: ByteArray? = null
        try {
            val stored = VaultCodec.decode(file.read(VaultCodec.MAX_FILE_BYTES))
            dek = dekFor(stored.header)
            verifySeal(stored, dek)
            val records = stored.records.associateBy { it.id }
            if (records.size != stored.records.size) throw CorruptVaultException("Registro repetido")
            return OpenVault(stored.header, dek, stored.generation, records)
        } catch (e: Throwable) {
            dek?.wipe()
            throw e
        }
    }

    private fun wrap(vaultId: UUID, dek: ByteArray, password: CharArray, params: KdfParams): VaultHeader {
        val salt = ByteArray(VaultCodec.SALT_BYTES).also(random::nextBytes)
        val wrapped = deriveKek(password, salt, params).useAndWipe { kek ->
            aead.encrypt(kek, dek, VaultCodec.dekAad(vaultId, params, salt))
        }
        return VaultHeader(vaultId, params, salt, wrapped)
    }

    private fun unwrap(header: VaultHeader, password: CharArray): ByteArray =
        deriveKek(password, header.salt, header.kdf).useAndWipe { kek ->
            aead.decrypt(kek, header.wrappedDek, VaultCodec.dekAad(header.vaultId, header.kdf, header.salt))
        }

    private fun deriveKek(password: CharArray, salt: ByteArray, params: KdfParams): ByteArray =
        encodePassword(password).useAndWipe { kdf.derive(it, salt, params) }

    private fun verifySeal(stored: VaultFile, dek: ByteArray) {
        val expected = try {
            aead.decrypt(dek, stored.seal, VaultCodec.sealAad(stored.header.vaultId, stored.generation))
        } catch (_: AuthenticationFailedException) {
            throw CorruptVaultException("Selo do cofre inválido")
        }
        if (!MessageDigest.isEqual(expected, sha256(stored.sealedPart))) {
            throw CorruptVaultException("Conteúdo do cofre não confere com o selo")
        }
    }

    private fun randomId(): UUID {
        val bytes = ByteBuffer.wrap(ByteArray(16).also(random::nextBytes))
        return UUID(bytes.long, bytes.long)
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    /** Cofre aberto. Guarda a DEK até [close]; os registros ficam cifrados na memória. */
    inner class OpenVault internal constructor(
        header: VaultHeader,
        private val dek: ByteArray,
        private var generation: Long,
        private var records: Map<UUID, EncryptedRecord>,
    ) : AutoCloseable {

        internal var header = header
            private set

        private var closed = false

        val recordIds: Set<UUID> @Synchronized get() = records.keys

        /** Quem chama deve zerar o resultado. */
        @Synchronized
        fun read(id: UUID): ByteArray {
            checkOpen()
            val record = records[id] ?: throw NoSuchElementException("Registro inexistente")
            return aead.decrypt(dek, record.content, VaultCodec.recordAad(header.vaultId, id, record.version))
        }

        /** Fotografia de todos os registros decifrados. Quem chama deve zerar cada valor. */
        @Synchronized
        fun readAll(): Map<UUID, ByteArray> {
            val all = LinkedHashMap<UUID, ByteArray>()
            try {
                records.keys.forEach { all[it] = read(it) }
                checkOpen()
                return all
            } catch (e: Throwable) {
                all.values.forEach { it.wipe() }
                throw e
            }
        }

        /** Cria ou atualiza todos em uma única gravação atômica: ou entram todos, ou nenhum. */
        @Synchronized
        fun putAll(contents: Map<UUID, ByteArray>) {
            checkOpen()
            if (contents.isEmpty()) return
            save(header, records + contents.mapValues { (id, content) ->
                seal(id, (records[id]?.version ?: 0) + 1, content)
            })
        }

        /** Não zera [content], que pertence a quem chama. */
        @Synchronized
        fun add(content: ByteArray): UUID {
            checkOpen()
            val id = randomId()
            save(header, records + (id to seal(id, 1, content)))
            return id
        }

        @Synchronized
        fun update(id: UUID, content: ByteArray) {
            checkOpen()
            val current = records[id] ?: throw NoSuchElementException("Registro inexistente")
            save(header, records + (id to seal(id, current.version + 1, content)))
        }

        @Synchronized
        fun remove(id: UUID) {
            checkOpen()
            if (id in records) save(header, records - id)
        }

        /** Cifra a DEK com o [cipher] já liberado pela biometria. */
        @Synchronized
        fun wrapDek(cipher: Cipher): Sealed {
            checkOpen()
            cipher.updateAAD(VaultCodec.biometricAad(header.vaultId))
            return Sealed(cipher.iv, cipher.doFinal(dek))
        }

        /** Recifra só a DEK, com salt e KEK novos. Exige a senha atual. */
        @Synchronized
        fun changePassword(current: CharArray, new: CharArray, params: KdfParams = header.kdf) {
            try {
                checkOpen()
                unwrap(header, current).wipe()
                save(wrap(header.vaultId, dek, new, params), records)
            } finally {
                current.wipe()
                new.wipe()
            }
        }

        @Synchronized
        override fun close() {
            closed = true
            dek.wipe()
            records = emptyMap()
        }

        /** O estado em memória só muda depois que o disco confirma a gravação. */
        internal fun save(newHeader: VaultHeader, newRecords: Map<UUID, EncryptedRecord>) {
            val newGeneration = generation + 1
            val sealedPart = VaultCodec.encodeSealedPart(newHeader, newGeneration, newRecords.values)
            val seal = aead.encrypt(dek, sha256(sealedPart), VaultCodec.sealAad(newHeader.vaultId, newGeneration))
            val bytes = VaultCodec.appendSeal(sealedPart, seal)
            check(bytes.size <= VaultCodec.MAX_FILE_BYTES) { "Cofre acima do tamanho permitido" }
            file.write(bytes) { verifySeal(VaultCodec.decode(it), dek) }
            header = newHeader
            records = newRecords
            generation = newGeneration
        }

        private fun seal(id: UUID, version: Long, content: ByteArray) =
            EncryptedRecord(id, version, aead.encrypt(dek, content, VaultCodec.recordAad(header.vaultId, id, version)))

        private fun checkOpen() {
            if (closed) throw VaultLockedException()
        }
    }
}
