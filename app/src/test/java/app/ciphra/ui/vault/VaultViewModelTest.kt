package app.ciphra.ui.vault

import app.ciphra.R
import app.ciphra.session.ClipboardGuard
import app.ciphra.session.FakeTasks
import app.ciphra.session.SensitiveClipboard
import app.ciphra.session.SessionFixture
import app.ciphra.storage.FaultyOps
import app.ciphra.vault.CharacterSet
import app.ciphra.vault.VaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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

@OptIn(ExperimentalCoroutinesApi::class)
class VaultViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private lateinit var fixture: SessionFixture
    private lateinit var viewModel: VaultViewModel
    private var copied: String? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        fixture = SessionFixture(folder.root)
        fixture.create()
        val clipboard = object : SensitiveClipboard {
            override fun put(text: CharArray) {
                copied = String(text)
            }

            override fun clear() {
                copied = null
            }
        }
        viewModel = VaultViewModel(
            fixture.session,
            VaultRepository(fixture.session) { 1 },
            ClipboardGuard(clipboard, FakeTasks()) { 0 },
            worker = dispatcher,
        )
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun test(block: TestScope.() -> Unit) = runTest(dispatcher) {
        runCurrent()
        block()
    }

    private fun TestScope.add(title: String, password: String = "p", category: String = "") {
        viewModel.openEditor(null)
        runCurrent()
        viewModel.form.title.set(title.toCharArray())
        viewModel.form.password.set(password.toCharArray())
        viewModel.form.category.set(category.toCharArray())
        viewModel.save()
        runCurrent()
    }

    private val detail get() = viewModel.screen as VaultScreen.Detail
    private fun titles() = viewModel.items.map { it.title }

    @Test
    fun `cria, edita e exclui`() = test {
        assertTrue(viewModel.isEmpty)
        add("Banco")
        assertEquals("Banco", detail.item.title)
        assertEquals("", viewModel.form.password.text.toString())

        viewModel.openEditor(detail.item.id)
        runCurrent()
        assertEquals("p", viewModel.form.password.text.toString())
        assertFalse(viewModel.form.changed)
        viewModel.form.title.set("Banco novo".toCharArray())
        assertTrue(viewModel.form.changed)
        viewModel.save()
        runCurrent()
        assertEquals(listOf("Banco novo"), titles())

        viewModel.delete(detail.item.id)
        runCurrent()
        assertEquals(VaultScreen.List, viewModel.screen)
        assertTrue(viewModel.isEmpty)
    }

    @Test
    fun `titulo vazio nao e salvo`() = test {
        add("  ")
        assertEquals(R.string.error_title_required, viewModel.notice)
        assertTrue(viewModel.screen is VaultScreen.Edit)
        assertTrue(viewModel.isEmpty)
    }

    @Test
    fun `falha ao gravar mantem o formulario preenchido`() = test {
        fixture.ops.failAt = FaultyOps.Step.BEFORE_MOVE
        add("Banco", "digitada")
        assertEquals(R.string.error_storage, viewModel.notice)
        assertEquals("digitada", viewModel.form.password.text.toString())
        fixture.ops.failAt = FaultyOps.Step.NONE
        viewModel.save()
        runCurrent()
        assertEquals(listOf("Banco"), titles())
    }

    @Test
    fun `busca e categoria filtram, e categoria extinta e desmarcada`() = test {
        add("Banco", category = "Casa")
        add("E-mail", category = " Trabalho ")
        assertEquals(listOf("Casa", "Trabalho"), viewModel.categories)
        viewModel.selectCategory("Trabalho")
        assertEquals(listOf("E-mail"), titles())
        viewModel.delete(detail.item.id)
        runCurrent()
        assertNull(viewModel.category)
        viewModel.query.set("ban".toCharArray())
        assertEquals(listOf("Banco"), titles())
        viewModel.query.set("zzz".toCharArray())
        assertEquals(emptyList<String>(), titles())
    }

    @Test
    fun `senha fica oculta, aparece sob pedido e some em 15 segundos`() = test {
        add("Banco", "secreta")
        assertNull(viewModel.revealed)
        viewModel.togglePassword()
        runCurrent()
        assertEquals("secreta", viewModel.revealed)
        advanceTimeBy(14_999)
        assertEquals("secreta", viewModel.revealed)
        advanceTimeBy(2)
        assertNull(viewModel.revealed)
        viewModel.togglePassword()
        runCurrent()
        viewModel.togglePassword()
        assertNull(viewModel.revealed)
    }

    @Test
    fun `copiar usa a area de transferencia protegida`() = test {
        add("Banco", "secreta")
        viewModel.copyPassword(detail.item.id)
        runCurrent()
        assertEquals("secreta", copied)
        assertEquals(R.string.notice_copied, viewModel.notice)
        assertNull(viewModel.revealed)
    }

    @Test
    fun `bloqueio apaga lista, detalhes, senha visivel e formulario`() = test {
        add("Banco", "secreta", "Casa")
        viewModel.query.set("ban".toCharArray())
        viewModel.togglePassword()
        runCurrent()
        fixture.session.lock()
        runCurrent()
        assertEquals(VaultScreen.List, viewModel.screen)
        assertTrue(viewModel.isEmpty)
        assertNull(viewModel.revealed)
        assertEquals("", viewModel.query.text.toString())

        fixture.unlock()
        runCurrent()
        assertEquals(listOf("Banco"), titles())
        viewModel.openEditor(viewModel.items.single().id)
        runCurrent()
        fixture.session.lock()
        runCurrent()
        assertEquals("", viewModel.form.password.text.toString())
    }

    @Test
    fun `resultado que chega depois do bloqueio e descartado`() = test {
        add("Banco", "secreta")
        val id = detail.item.id
        viewModel.openList()
        viewModel.openDetail(id)
        fixture.session.lock()
        runCurrent()
        assertEquals(VaultScreen.List, viewModel.screen)
        assertTrue(viewModel.isEmpty)
    }

    @Test
    fun `gerador preenche o campo de senha`() = test {
        viewModel.openEditor(null)
        runCurrent()
        viewModel.generate(24, setOf(CharacterSet.DIGITS))
        assertTrue(viewModel.form.password.text.toString().matches(Regex("\\d{24}")))
    }
}
