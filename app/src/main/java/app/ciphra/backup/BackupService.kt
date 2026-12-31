package app.ciphra.backup

import app.ciphra.crypto.Aead
import app.ciphra.crypto.Argon2idKdf
import app.ciphra.crypto.AuthenticationFailedException
import app.ciphra.crypto.Kdf
import app.ciphra.crypto.KdfParams
import app.ciphra.crypto.TAG_BYTES
import app.ciphra.crypto.encodePassword
import app.ciphra.crypto.useAndWipe
import app.ciphra.crypto.wipe
import app.ciphra.session.VaultSession
import app.ciphra.vault.CredentialCodec
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.UUID

data class RestoreSummary(val added: Int, val updated: Int, val unchanged: Int)

/** Demora: chame fora da thread principal. As senhas recebidas são sempre zeradas. */
class BackupService(
    private val session: VaultSession,
    private val kdf: Kdf = Argon2idKdf,
    private val random: SecureRandom = SecureRandom(),
) {
    private val aead = Aead(random)

    /** Devolve o arquivo já cifrado. Exige o cofre aberto. */
    fun export(password: CharArray): ByteArray = try {
        val records = session.withVault { it.readAll() }
        val plaintext = try {
            BackupCodec.encodeRecords(records)
        } finally {
            records.values.forEach { it.wipe() }
        }
        plaintext.useAndWipe { seal(it, password) }
    } finally {
        password.wipe()
    }

    /**
     * Mescla o backup ao cofre aberto. Para um item que existe nos dois, vale a alteração mais recente;
     * no empate, fica o do cofre. Nada é gravado antes de o backup inteiro ser decifrado e validado, e a
     * gravação é uma só: em caso de erro, o cofre continua como estava.
     *
     * Lança [AuthenticationFailedException] para senha errada ou arquivo adulterado.
     */
    fun restore(file: ByteArray, password: CharArray): RestoreSummary {
        val incoming = try {
            unseal(BackupCodec.decode(file), password)
        } finally {
            password.wipe()
        }
        try {
            val dates = incoming.mapValues { updatedAt(it.value) }
            return session.withVault { vault ->
                // Trava o cofre para que nada mude entre a comparação e a gravação.
                synchronized(vault) {
                    val existing = vault.recordIds
                    val newer = incoming.filterKeys { id ->
                        id !in existing || dates.getValue(id) > vault.read(id).useAndWipe(::updatedAt)
                    }
                    vault.putAll(newer)
                    val added = newer.keys.count { it !in existing }
                    RestoreSummary(added, newer.size - added, incoming.size - newer.size)
                }
            }
        } finally {
            incoming.values.forEach { it.wipe() }
        }
    }

    private fun seal(plaintext: ByteArray, password: CharArray): ByteArray {
        val salt = ByteArray(BackupCodec.SALT_BYTES).also(random::nextBytes)
        val id = ByteBuffer.wrap(ByteArray(16).also(random::nextBytes)).let { UUID(it.long, it.long) }
        val (key, params) = deriveStrongest(password, salt)
        return key.useAndWipe {
            fun header(nonce: ByteArray) =
                BackupHeader(id, params, salt, nonce, plaintext.size.toLong() + TAG_BYTES)
            val sealed = aead.encrypt(key, plaintext) { nonce -> BackupCodec.aad(header(nonce)) }
            val file = BackupCodec.encode(header(sealed.nonce), sealed.ciphertext)
            check(file.size <= BackupCodec.MAX_FILE_BYTES) { "Backup acima do tamanho permitido" }
            // Um backup que não abre é pior que nenhum: confere antes de entregar.
            val reopened = BackupCodec.decode(file)
            aead.decrypt(key, reopened.content, BackupCodec.aad(reopened.header)).useAndWipe {
                check(it.contentEquals(plaintext)) { "O backup gerado não confere" }
            }
            file
        }
    }

    /** O backup sai do aparelho, então usa o custo padrão mesmo que o cofre use um menor. */
    private fun deriveStrongest(password: CharArray, salt: ByteArray): Pair<ByteArray, KdfParams> = try {
        derive(password, salt, KdfParams.DEFAULT) to KdfParams.DEFAULT
    } catch (_: OutOfMemoryError) {
        derive(password, salt, KdfParams.MINIMUM) to KdfParams.MINIMUM
    }

    private fun unseal(backup: BackupFile, password: CharArray): Map<UUID, ByteArray> =
        derive(password, backup.header.salt, backup.header.kdf)
            .useAndWipe { key -> aead.decrypt(key, backup.content, BackupCodec.aad(backup.header)) }
            .useAndWipe(BackupCodec::decodeRecords)

    private fun derive(password: CharArray, salt: ByteArray, params: KdfParams): ByteArray =
        encodePassword(password).useAndWipe { kdf.derive(it, salt, params) }

    /** Decodifica o registro inteiro, o que também o valida. */
    private fun updatedAt(content: ByteArray): Long =
        CredentialCodec.decode(content).let { data -> data.updatedAt.also { data.wipe() } }
}
