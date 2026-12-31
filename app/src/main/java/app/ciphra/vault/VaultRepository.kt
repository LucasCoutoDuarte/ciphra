package app.ciphra.vault

import app.ciphra.crypto.useAndWipe
import app.ciphra.crypto.wipe
import app.ciphra.session.VaultSession
import java.util.UUID

/** CRUD das credenciais. Todas as funções acessam disco ou criptografia: chame fora da thread principal. */
class VaultRepository(private val session: VaultSession, private val nowMillis: () -> Long) {

    fun list(): List<CredentialSummary> = session.withVault { vault ->
        vault.recordIds.map { id ->
            val data = vault.read(id).useAndWipe(CredentialCodec::decode)
            try {
                CredentialSummary(
                    id, String(data.title), String(data.username), String(data.url), String(data.category),
                )
            } finally {
                data.wipe()
            }
        }.sortedWith(compareBy({ fold(it.title) }, { fold(it.username) }))
    }

    /** Quem chama deve zerar o resultado. */
    fun load(id: UUID): CredentialData = session.withVault { it.read(id).useAndWipe(CredentialCodec::decode) }

    /** Cria quando [id] é null. Fica com os campos recebidos e os zera. */
    fun save(
        id: UUID?,
        title: CharArray,
        username: CharArray,
        password: CharArray,
        url: CharArray,
        notes: CharArray,
        category: CharArray,
    ): UUID {
        val now = nowMillis()
        try {
            return session.withVault { vault ->
                val createdAt = if (id == null) {
                    now
                } else {
                    vault.read(id).useAndWipe(CredentialCodec::decode).let { old -> old.createdAt.also { old.wipe() } }
                }
                val data = CredentialData(title, username, password, url, notes, category, createdAt, now)
                CredentialCodec.encode(data).useAndWipe { bytes ->
                    if (id == null) vault.add(bytes) else id.also { vault.update(it, bytes) }
                }
            }
        } finally {
            for (field in listOf(title, username, password, url, notes, category)) field.wipe()
        }
    }

    fun delete(id: UUID) = session.withVault { it.remove(id) }
}
