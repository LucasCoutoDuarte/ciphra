package app.ciphra.ui.backup

import app.ciphra.R
import app.ciphra.backup.BackupService
import app.ciphra.backup.Documents
import app.ciphra.backup.RestoreSummary
import app.ciphra.session.SessionFixture
import app.ciphra.vault.VaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
class BackupViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val files = mutableMapOf<String, ByteArray>()
    private var diskFull = false
    private val documents = object : Documents {
        override fun write(uri: String, bytes: ByteArray) {
            if (diskFull) throw IOException("cheio")
            files[uri] = bytes
        }

        override fun read(uri: String) = files[uri] ?: throw IOException("sumiu")
    }
    private val dispatcher = StandardTestDispatcher()
    private lateinit var fixture: SessionFixture
    private lateinit var repository: VaultRepository
    private lateinit var viewModel: BackupViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        fixture = SessionFixture(folder.root)
        fixture.create()
        repository = VaultRepository(fixture.session) { 1 }
        val service = BackupService(fixture.session, { p, s, _ -> MessageDigest.getInstance("SHA-256").digest(p + s) })
        viewModel = BackupViewModel(service, documents, dispatcher)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun save(title: String) = repository.save(
        null, title.toCharArray(), CharArray(0), CharArray(0), CharArray(0), CharArray(0), CharArray(0),
    )

    private fun TestScope.export(uri: String?) {
        viewModel.prepareExport("senha".toCharArray())
        runCurrent()
        assertTrue(viewModel.chooseDestination)
        viewModel.destinationOpened()
        viewModel.exportTo(uri)
        runCurrent()
    }

    @Test
    fun `exporta e restaura mesmo com bloqueio durante a escolha do arquivo`() = runTest(dispatcher) {
        val id = save("Banco")
        viewModel.prepareExport("senha".toCharArray())
        runCurrent()
        fixture.session.lock()
        viewModel.exportTo("doc")
        runCurrent()
        assertEquals(R.string.backup_done, viewModel.message)

        fixture.unlock()
        repository.delete(id)
        viewModel.restoreFrom("doc")
        fixture.session.lock()
        viewModel.restore("senha".toCharArray())
        runCurrent()
        assertEquals(R.string.error_backup_locked, viewModel.message)
        assertEquals("doc", viewModel.pendingRestore)

        fixture.unlock()
        viewModel.restore("senha".toCharArray())
        runCurrent()
        assertEquals(RestoreSummary(1, 0, 0), viewModel.restored)
        assertNull(viewModel.pendingRestore)
        assertEquals(listOf("Banco"), repository.list().map { it.title })
    }

    @Test
    fun `senha errada permite tentar de novo`() = runTest(dispatcher) {
        export("doc")
        viewModel.restoreFrom("doc")
        viewModel.restore("errada".toCharArray())
        runCurrent()
        assertEquals(R.string.error_backup_password, viewModel.message)
        assertEquals("doc", viewModel.pendingRestore)
        assertFalse(viewModel.busy)
    }

    @Test
    fun `erros de arquivo sao informados`() = runTest(dispatcher) {
        diskFull = true
        export("doc")
        assertEquals(R.string.error_backup_write, viewModel.message)
        viewModel.restoreFrom("inexistente")
        viewModel.restore("senha".toCharArray())
        runCurrent()
        assertEquals(R.string.error_backup_read, viewModel.message)
        files["foto"] = ByteArray(300)
        viewModel.restoreFrom("foto")
        viewModel.restore("senha".toCharArray())
        runCurrent()
        assertEquals(R.string.error_backup_invalid, viewModel.message)
    }

    @Test
    fun `cancelar a escolha nao grava nada, e arquivo sem conteudo e avisado`() = runTest(dispatcher) {
        export(null)
        assertNull(viewModel.message)
        assertTrue(files.isEmpty())
        viewModel.exportTo("doc") // o app foi encerrado durante a escolha
        assertEquals(R.string.error_backup_write, viewModel.message)
    }
}
