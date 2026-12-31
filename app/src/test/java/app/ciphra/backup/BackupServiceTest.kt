package app.ciphra.backup

import app.ciphra.crypto.AuthenticationFailedException
import app.ciphra.crypto.Kdf
import app.ciphra.crypto.KdfParams
import app.ciphra.session.SessionFixture
import app.ciphra.storage.CorruptVaultException
import app.ciphra.storage.FaultyOps
import app.ciphra.storage.VaultLockedException
import app.ciphra.vault.VaultRepository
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
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class BackupServiceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val buffers = mutableListOf<ByteArray>()
    private val usedParams = mutableListOf<KdfParams>()
    private val fastKdf = Kdf { password, salt, params ->
        usedParams += params
        MessageDigest.getInstance("SHA-256").digest(password + salt).also {
            buffers += password
            buffers += it
        }
    }

    /** Um aparelho com o próprio cofre. */
    private inner class Device(name: String) {
        var now = 100L
        val fixture = SessionFixture(folder.newFolder(name)).also { it.create() }
        val repository = VaultRepository(fixture.session) { now }
        val service = BackupService(fixture.session, fastKdf)

        fun save(title: String, id: UUID? = null, password: String = "s-$title") = repository.save(
            id, title.toCharArray(), CharArray(0), password.toCharArray(), CharArray(0), CharArray(0), CharArray(0),
        )

        fun titles() = repository.list().map { it.title }
        fun export() = service.export(password())
        fun restore(file: ByteArray, text: String = SECRET) = service.restore(file, password(text))
    }

    private lateinit var phone: Device
    private lateinit var other: Device

    @Before
    fun setUp() {
        phone = Device("a")
        other = Device("b")
    }

    @Test
    fun `exporta, valida e restaura em outro aparelho com Argon2id real`() {
        val id = phone.save("Banco", password = "segredo \u00e9")
        phone.save("E-mail")
        val file = BackupService(phone.fixture.session).export(password())
        assertEquals(KdfParams.DEFAULT, BackupCodec.decode(file).header.kdf)

        val service = BackupService(other.fixture.session)
        assertThrows(AuthenticationFailedException::class.java) { service.restore(file, password("errada")) }
        assertEquals(RestoreSummary(added = 2, updated = 0, unchanged = 0), service.restore(file, password()))

        // Reabre do disco para provar que foi gravado.
        val reopened = other.fixture.open().also(other.fixture::unlock)
        val repository = VaultRepository(reopened) { 0 }
        assertEquals(listOf("Banco", "E-mail"), repository.list().map { it.title })
        val data = repository.load(id)
        assertArrayEquals("segredo \u00e9".toCharArray(), data.password)
        assertEquals(100L, data.updatedAt)
    }

    @Test
    fun `formato segue o documento`() {
        val id = phone.save("T")
        val file = phone.export()
        val input = ByteBuffer.wrap(file)
        assertEquals("CPHB", String(ByteArray(4).also(input::get)))
        assertEquals(1, input.short.toInt())
        input.position(input.position() + 16)
        assertEquals(1, input.get().toInt())
        assertEquals(listOf(65_536, 3), listOf(input.int, input.int))
        assertEquals(1, input.get().toInt())
        val salt = ByteArray(16).also(input::get)
        val nonce = ByteArray(12).also(input::get)
        assertEquals((file.size - 68).toLong(), input.long)
        assertEquals(68, input.position())

        // Decifra sem usar o código do app.
        val key = MessageDigest.getInstance("SHA-256").digest(SECRET.toByteArray() + salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD("ciphra/backup/v1".toByteArray() + file.copyOf(68))
        val plaintext = ByteBuffer.wrap(cipher.doFinal(file, 68, file.size - 68))
        assertEquals(1, plaintext.int)
        assertEquals(id, UUID(plaintext.long, plaintext.long))
        assertEquals(plaintext.int, plaintext.remaining())
    }

    @Test
    fun `mescla mantendo a versao mais recente`() {
        val shared = phone.save("comum")
        val stale = phone.save("antigo no backup")
        val same = phone.save("igual")
        other.restore(phone.export())

        phone.now = 200
        phone.save("comum v2", shared)
        other.now = 300
        other.save("editado depois no cofre", stale)
        other.save("so no cofre")
        assertEquals(RestoreSummary(added = 0, updated = 1, unchanged = 2), other.restore(phone.export()))
        assertEquals(listOf("comum v2", "editado depois no cofre", "igual", "so no cofre"), other.titles())
        assertEquals("igual", String(other.repository.load(same).title))

        val before = other.fixture.vaultFile.readBytes()
        assertEquals(RestoreSummary(0, 0, 3), other.restore(phone.export()))
        assertArrayEquals("sem novidade, nada e regravado", before, other.fixture.vaultFile.readBytes())
    }

    @Test
    fun `qualquer byte alterado e rejeitado sem tocar no cofre`() {
        phone.save("x")
        other.save("meu")
        val file = phone.export()
        val before = other.fixture.vaultFile.readBytes()
        for (index in file.indices) {
            val tampered = file.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            val error = runCatching { other.restore(tampered) }.exceptionOrNull()
            assertTrue(
                "byte $index: $error",
                error is AuthenticationFailedException || error is InvalidBackupException ||
                    error is UnsupportedBackupVersionException,
            )
        }
        assertArrayEquals(before, other.fixture.vaultFile.readBytes())
        assertEquals(listOf("meu"), other.titles())
    }

    @Test
    fun `arquivo truncado, com sobra ou alheio e recusado antes do KDF`() {
        phone.save("x")
        val file = phone.export()
        usedParams.clear()
        for (size in file.indices) {
            assertThrows(InvalidBackupException::class.java) { other.restore(file.copyOf(size)) }
        }
        assertThrows(InvalidBackupException::class.java) { other.restore(file + 0) }
        assertThrows(InvalidBackupException::class.java) { other.restore(ByteArray(500) { 'a'.code.toByte() }) }
        // Memória absurda pedida por um arquivo malicioso.
        val greedy = file.copyOf().also { ByteBuffer.wrap(it).putInt(23, Int.MAX_VALUE) }
        assertThrows(InvalidBackupException::class.java) { other.restore(greedy) }
        assertTrue(usedParams.isEmpty())
    }

    @Test
    fun `falha de disco na restauracao faz rollback completo`() {
        phone.save("a")
        phone.save("b")
        val file = phone.export()
        other.save("meu")
        val before = other.fixture.vaultFile.readBytes()
        for (step in listOf(
            FaultyOps.Step.HALF_WRITE, FaultyOps.Step.CORRUPT_READ_BACK, FaultyOps.Step.BEFORE_MOVE,
        )) {
            other.fixture.ops.failAt = step
            assertThrows(IOException::class.java) { other.restore(file) }
            other.fixture.ops.failAt = FaultyOps.Step.NONE
            assertArrayEquals("$step", before, other.fixture.vaultFile.readBytes())
            assertEquals("$step", listOf("meu"), other.titles())
        }
        assertEquals(2, other.restore(file).added)
        assertEquals(listOf("a", "b", "meu"), other.titles())
    }

    @Test
    fun `um registro invalido recusa o backup inteiro`() {
        val good = phone.save("bom")
        val content = phone.fixture.session.withVault { it.read(good) }
        phone.fixture.session.withVault { it.putAll(mapOf(UUID.randomUUID() to ByteArray(5), good to content)) }
        val before = other.fixture.vaultFile.readBytes()
        val file = phone.export()
        assertThrows(CorruptVaultException::class.java) { other.restore(file) }
        assertArrayEquals(before, other.fixture.vaultFile.readBytes())
    }

    @Test
    fun `conteudo malformado e recusado`() {
        val id = UUID.randomUUID()
        val valid = BackupCodec.encodeRecords(mapOf(id to byteArrayOf(1, 2, 3)))
        assertArrayEquals(byteArrayOf(1, 2, 3), BackupCodec.decodeRecords(valid).getValue(id))
        val repeated = byteArrayOf(0, 0, 0, 2) + valid.drop(4) + valid.drop(4)
        val hugeCount = valid.copyOf().also { it[0] = 0x7F }
        val hugeSize = valid.copyOf().also { it[20] = 0x7F }
        for (bytes in listOf(repeated, hugeCount, hugeSize, valid + 0, valid.copyOf(10), ByteArray(0))) {
            assertThrows(InvalidBackupException::class.java) { BackupCodec.decodeRecords(bytes) }
        }
    }

    @Test
    fun `cofre vazio tambem pode ser exportado`() {
        assertEquals(RestoreSummary(0, 0, 0), other.restore(phone.export()))
    }

    @Test
    fun `cada backup usa salt e nonce novos e nada fica em claro`() {
        phone.save("TITULO-VISIVEL")
        val first = phone.export()
        val second = phone.export()
        val headers = listOf(first, second).map { BackupCodec.decode(it).header }
        assertNotEquals(headers[0].salt.toList(), headers[1].salt.toList())
        assertNotEquals(headers[0].nonce.toList(), headers[1].nonce.toList())
        assertNotEquals(headers[0].backupId, headers[1].backupId)
        assertFalse(first.toString(Charsets.ISO_8859_1).contains("VISIVEL"))
    }

    @Test
    fun `senhas e chaves sao zeradas, com sucesso ou erro`() {
        phone.save("x")
        val passwords = List(4) { password() }
        val file = phone.service.export(passwords[0])
        other.service.restore(file, passwords[1])
        assertThrows(InvalidBackupException::class.java) { other.service.restore(ByteArray(3), passwords[2]) }
        phone.fixture.session.lock()
        assertThrows(VaultLockedException::class.java) { phone.service.export(passwords[3]) }
        assertTrue(passwords.all { p -> p.all { it == '\u0000' } })
        assertEquals(4, buffers.size)
        assertTrue(buffers.all { b -> b.all { it == 0.toByte() } })
    }

    @Test
    fun `leitura limitada recusa arquivo enorme`() {
        assertEquals(100, ByteArray(100).inputStream().readLimited(100).size)
        assertThrows(InvalidBackupException::class.java) { ByteArray(101).inputStream().readLimited(100) }
    }

    private companion object {
        const val SECRET = "senha do backup"
        fun password(text: String = SECRET) = text.toCharArray()
    }
}
