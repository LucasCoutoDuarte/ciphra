package app.ciphra.storage

import app.ciphra.crypto.AuthenticationFailedException
import app.ciphra.crypto.KEY_BYTES
import app.ciphra.crypto.Kdf
import app.ciphra.crypto.KdfParams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

/** Falha no passo escolhido, imitando queda de energia ou disco com defeito. */
class FaultyOps : FileOps {
    enum class Step { NONE, HALF_WRITE, CORRUPT_READ_BACK, BEFORE_MOVE, SYNC_DIRECTORY }

    var failAt = Step.NONE

    override fun writeAndSync(file: File, bytes: ByteArray) {
        if (failAt == Step.HALF_WRITE) {
            file.writeBytes(bytes.copyOf(bytes.size / 2))
            throw IOException("queda durante a escrita")
        }
        DiskFileOps.writeAndSync(file, bytes)
    }

    override fun read(file: File): ByteArray = DiskFileOps.read(file).also {
        if (failAt == Step.CORRUPT_READ_BACK) it[it.size / 2] = (it[it.size / 2] + 1).toByte()
    }

    override fun moveAtomically(from: File, to: File) {
        if (failAt == Step.BEFORE_MOVE) throw IOException("queda antes do rename")
        DiskFileOps.moveAtomically(from, to)
    }

    override fun syncDirectory(directory: File) {
        if (failAt == Step.SYNC_DIRECTORY) throw IOException("fsync do diretorio falhou")
    }
}

/** KDF rápido, só para testes que não tratam do Argon2id. Guarda os buffers para conferir a limpeza. */
private class RecordingKdf : Kdf {
    val buffers = mutableListOf<ByteArray>()

    override fun derive(password: ByteArray, salt: ByteArray, params: KdfParams): ByteArray {
        val key = MessageDigest.getInstance("SHA-256").digest(password + salt + params.toString().toByteArray())
        buffers += password
        buffers += key
        return key
    }
}

private class RecordingRandom : SecureRandom() {
    val keys = mutableListOf<ByteArray>()

    override fun nextBytes(bytes: ByteArray) {
        super.nextBytes(bytes)
        if (bytes.size == KEY_BYTES) keys += bytes
    }
}

class VaultStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var file: File
    private val ops = FaultyOps()
    private val kdf = RecordingKdf()
    private val random = RecordingRandom()

    @Before
    fun setUp() {
        file = File(folder.root, "vault.cph")
    }

    private fun store() = VaultStore(file, kdf, random, ops)
    private fun password(text: String = "senha correta") = text.toCharArray()
    private val temporary get() = File(file.path + ".tmp")

    @Test
    fun `ciclo completo com Argon2id real`() {
        val store = VaultStore(file)
        val id = store.create(password(), KdfParams.MINIMUM).use { it.add("conteudo".toByteArray()) }
        store.open(password()).use { assertArrayEquals("conteudo".toByteArray(), it.read(id)) }
        assertThrows(AuthenticationFailedException::class.java) { store.open(password("senha errada")) }
    }

    @Test
    fun `criar nunca sobrescreve um cofre existente`() {
        store().create(password()).close()
        val before = file.readBytes()
        assertThrows(IllegalStateException::class.java) { store().create(password("outra")) }
        assertArrayEquals(before, file.readBytes())
    }

    @Test
    fun `adiciona, atualiza e remove de forma persistente`() {
        val vault = store().create(password())
        val first = vault.add("um".toByteArray())
        val second = vault.add("dois".toByteArray())
        vault.update(first, "um novo".toByteArray())
        vault.remove(second)
        vault.close()

        store().open(password()).use {
            assertEquals(setOf(first), it.recordIds)
            assertArrayEquals("um novo".toByteArray(), it.read(first))
            assertThrows(NoSuchElementException::class.java) { it.read(second) }
        }
        val stored = VaultCodec.decode(file.readBytes())
        assertEquals(5L, stored.generation)
        assertEquals(2L, stored.records.single().version)
    }

    @Test
    fun `conteudo nao aparece em claro no arquivo`() {
        store().create(password()).use { it.add("TEXTO-SECRETO".toByteArray()) }
        val raw = file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("TEXTO-SECRETO"))
        assertFalse(raw.contains("senha correta"))
    }

    @Test
    fun `alterar qualquer byte do arquivo impede a abertura`() {
        store().create(password()).use { it.add("dados".toByteArray()) }
        val original = file.readBytes()
        for (index in original.indices) {
            file.writeBytes(original.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() })
            val error = runCatching { store().open(password()) }.exceptionOrNull()
            assertTrue(
                "byte $index: $error",
                error is AuthenticationFailedException || error is CorruptVaultException ||
                    error is UnsupportedVaultVersionException,
            )
        }
        file.writeBytes(original)
        store().open(password()).close()
    }

    @Test
    fun `arquivo truncado ou com sobra e recusado`() {
        store().create(password()).use { it.add("dados".toByteArray()) }
        val original = file.readBytes()
        for (size in original.indices) {
            assertThrows(CorruptVaultException::class.java) { VaultCodec.decode(original.copyOf(size)) }
        }
        assertThrows(CorruptVaultException::class.java) { VaultCodec.decode(original + 0) }
    }

    @Test
    fun `selo detecta registro removido, reordenado ou trocado por versao antiga`() {
        val vault = store().create(password())
        val id = vault.add("antigo".toByteArray())
        val old = VaultCodec.decode(file.readBytes()).records.single()
        vault.update(id, "novo".toByteArray())
        vault.add("outro".toByteArray())
        vault.close()

        val current = VaultCodec.decode(file.readBytes())
        val tampered = listOf(
            current.records.drop(1),
            current.records.reversed(),
            listOf(old) + current.records.drop(1),
            current.records + current.records.first(),
        )
        for (records in tampered) {
            val part = VaultCodec.encodeSealedPart(current.header, current.generation, records)
            file.writeBytes(VaultCodec.appendSeal(part, current.seal))
            assertThrows(CorruptVaultException::class.java) { store().open(password()) }
        }
    }

    @Test
    fun `conteudo de um registro nao pode ser movido para outro`() {
        val vaultId = UUID.randomUUID()
        val id = UUID.randomUUID()
        val aad = VaultCodec.recordAad(vaultId, id, 1).toList()
        assertNotEquals(aad, VaultCodec.recordAad(vaultId, UUID.randomUUID(), 1).toList())
        assertNotEquals(aad, VaultCodec.recordAad(vaultId, id, 2).toList())
        assertNotEquals(aad, VaultCodec.recordAad(UUID.randomUUID(), id, 1).toList())
    }

    @Test
    fun `nonces e salt mudam a cada gravacao`() {
        val nonces = mutableListOf<List<Byte>>()
        val salts = mutableListOf<List<Byte>>()
        fun collect() = VaultCodec.decode(file.readBytes()).let {
            nonces += it.seal.nonce.toList()
            salts += it.header.salt.toList()
            it
        }
        val vault = store().create(password())
        nonces += collect().header.wrappedDek.nonce.toList()
        val id = vault.add("x".toByteArray())
        repeat(50) {
            vault.update(id, "x".toByteArray())
            nonces += collect().records.single().content.nonce.toList()
        }
        vault.changePassword(password(), password("nova"))
        nonces += collect().header.wrappedDek.nonce.toList()
        vault.close()
        assertEquals(nonces.size, nonces.toSet().size)
        assertEquals(2, salts.toSet().size)
    }

    @Test
    fun `falha antes do rename preserva o cofre e o estado em memoria`() {
        val vault = store().create(password())
        val id = vault.add("valido".toByteArray())
        val before = file.readBytes()
        for (step in listOf(
            FaultyOps.Step.HALF_WRITE, FaultyOps.Step.CORRUPT_READ_BACK, FaultyOps.Step.BEFORE_MOVE,
        )) {
            ops.failAt = step
            assertThrows(IOException::class.java) { vault.update(id, "perdido".toByteArray()) }
            assertThrows(IOException::class.java) { vault.changePassword(password(), password("nova")) }
            ops.failAt = FaultyOps.Step.NONE
            assertArrayEquals("$step", before, file.readBytes())
            assertFalse("$step", temporary.exists())
            assertArrayEquals("valido".toByteArray(), vault.read(id))
        }
        vault.update(id, "gravado".toByteArray())
        vault.close()
        store().open(password()).use { assertArrayEquals("gravado".toByteArray(), it.read(id)) }
    }

    @Test
    fun `falha ao criar nao deixa cofre pela metade`() {
        ops.failAt = FaultyOps.Step.HALF_WRITE
        assertThrows(IOException::class.java) { store().create(password()) }
        assertFalse(file.exists() || temporary.exists())
        assertTrue(random.keys.single().all { it == 0.toByte() })
    }

    @Test
    fun `falha no fsync do diretorio mantem o arquivo novo integro`() {
        val vault = store().create(password())
        ops.failAt = FaultyOps.Step.SYNC_DIRECTORY
        val id = vault.add("novo".toByteArray())
        vault.close()
        store().open(password()).use { assertArrayEquals("novo".toByteArray(), it.read(id)) }
    }

    @Test
    fun `temporario deixado por uma queda e descartado`() {
        store().create(password()).close()
        temporary.writeBytes(file.readBytes().copyOf(40))
        store().open(password()).close()
        assertFalse(temporary.exists())
    }

    @Test
    fun `trocar a senha invalida a antiga e mantem os dados`() {
        val vault = store().create(password())
        val id = vault.add("dados".toByteArray())
        assertThrows(AuthenticationFailedException::class.java) {
            vault.changePassword(password("errada"), password("nova"))
        }
        vault.changePassword(password(), password("nova"))
        vault.close()
        assertThrows(AuthenticationFailedException::class.java) { store().open(password()) }
        store().open(password("nova")).use { assertArrayEquals("dados".toByteArray(), it.read(id)) }
    }

    @Test
    fun `senhas, KEK e DEK sao zeradas`() {
        val passwords = List(5) { password() }
        val vault = store().create(passwords[0])
        val dek = random.keys.single()
        assertTrue(dek.any { it != 0.toByte() })
        vault.changePassword(passwords[1], passwords[2])
        vault.close()
        assertTrue("DEK", dek.all { it == 0.toByte() })
        store().open(passwords[3]).close()
        val wrong = password("senha errada")
        assertThrows(AuthenticationFailedException::class.java) { store().open(wrong) }
        assertTrue("senhas", (passwords.take(4) + wrong).all { p -> p.all { it == '\u0000' } })
        assertEquals(10, kdf.buffers.size)
        assertTrue("senha UTF-8 e KEK", kdf.buffers.all { b -> b.all { it == 0.toByte() } })
    }

    @Test
    fun `cofre fechado recusa operacoes`() {
        val vault = store().create(password())
        val id = vault.add("x".toByteArray())
        vault.close()
        assertThrows(IllegalStateException::class.java) { vault.read(id) }
        assertThrows(IllegalStateException::class.java) { vault.add("y".toByteArray()) }
        assertThrows(IllegalStateException::class.java) { vault.remove(id) }
    }

    @Test
    fun `Argon2id e o KDF padrao do cofre`() {
        VaultStore(file).create(password(), KdfParams.MINIMUM).close()
        // Um KDF diferente nao pode abrir o arquivo.
        assertThrows(AuthenticationFailedException::class.java) { store().open(password()) }
    }
}
