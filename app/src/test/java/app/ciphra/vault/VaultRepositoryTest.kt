package app.ciphra.vault

import app.ciphra.session.SessionFixture
import app.ciphra.storage.FaultyOps
import app.ciphra.storage.VaultLockedException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.UUID

class VaultRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var fixture: SessionFixture
    private lateinit var repository: VaultRepository
    private var now = 100L

    @Before
    fun setUp() {
        fixture = SessionFixture(folder.root)
        fixture.create()
        repository = VaultRepository(fixture.session) { now }
    }

    private fun save(title: String, id: UUID? = null, password: String = "p-$title") = repository.save(
        id, title.toCharArray(), "user".toCharArray(), password.toCharArray(),
        "url".toCharArray(), "notas".toCharArray(), "cat".toCharArray(),
    )

    @Test
    fun `CRUD completo persiste apos reabrir`() {
        val first = save("Zeta")
        val second = save("\u00c1gua")
        val third = save("mel")
        assertEquals(listOf("\u00c1gua", "mel", "Zeta"), repository.list().map { it.title })
        now = 200
        assertEquals(first, save("Zeta 2", first, "nova"))
        repository.delete(second)

        val reopened = fixture.open().also(fixture::unlock)
        val other = VaultRepository(reopened) { now }
        assertEquals(setOf(first, third), other.list().map { it.id }.toSet())
        val data = other.load(first)
        assertArrayEquals("nova".toCharArray(), data.password)
        assertArrayEquals("notas".toCharArray(), data.notes)
        assertEquals(100L, data.createdAt)
        assertEquals(200L, data.updatedAt)
    }

    @Test
    fun `campos recebidos sao zerados, com sucesso ou erro`() {
        fun fields() = List(6) { "segredo".toCharArray() }
        fun save(f: List<CharArray>) = repository.save(null, f[0], f[1], f[2], f[3], f[4], f[5])
        val ok = fields().also { save(it) }
        fixture.ops.failAt = FaultyOps.Step.BEFORE_MOVE
        val failed = fields().also { assertThrows(IOException::class.java) { save(it) } }
        fixture.ops.failAt = FaultyOps.Step.NONE
        fixture.session.lock()
        val locked = fields().also { assertThrows(VaultLockedException::class.java) { save(it) } }
        assertTrue((ok + failed + locked).all { field -> field.all { it == '\u0000' } })
        fixture.unlock()
        assertEquals("so a gravacao confirmada existe", 1, repository.list().size)
    }

    @Test
    fun `cofre bloqueado recusa tudo`() {
        val id = save("x")
        fixture.session.lock()
        assertThrows(VaultLockedException::class.java) { repository.list() }
        assertThrows(VaultLockedException::class.java) { repository.load(id) }
        assertThrows(VaultLockedException::class.java) { repository.delete(id) }
    }

    @Test
    fun `nada da credencial aparece em claro no disco`() {
        save("TITULO-VISIVEL", password = "SENHA-VISIVEL")
        val raw = fixture.vaultFile.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("VISIVEL"))
    }
}
