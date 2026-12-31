package app.ciphra.ui

import app.ciphra.R
import app.ciphra.crypto.Kdf
import app.ciphra.crypto.KdfParams
import app.ciphra.session.FakeTasks
import app.ciphra.session.SessionStatus
import app.ciphra.session.VaultSession
import app.ciphra.storage.BootClock
import app.ciphra.storage.UnlockThrottle
import app.ciphra.storage.VaultStore
import app.ciphra.storage.WrappedKeyFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private lateinit var session: VaultSession

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val clock = object : BootClock {
            override fun elapsedMillis() = 1_000_000 + dispatcher.scheduler.currentTime
            override fun bootCount() = 1
        }
        session = VaultSession(
            VaultStore(File(folder.root, "vault.cph"), Kdf { p, s, _ -> MessageDigest.getInstance("SHA-256").digest(p + s) }),
            UnlockThrottle(File(folder.root, "attempts.cph"), clock),
            WrappedKeyFile(File(folder.root, "bio.cph")),
            FakeTasks(),
            clock::elapsedMillis,
            { 60_000 },
            {},
        )
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `cria, erra a senha, espera e desbloqueia`() = runTest(dispatcher) {
        val viewModel = AuthViewModel(session, dispatcher) { KdfParams.MINIMUM }
        val typed = "certa".toCharArray()
        viewModel.create(typed)
        assertTrue(viewModel.busy)
        advanceUntilIdle()
        assertEquals(SessionStatus.UNLOCKED, session.status.value)
        assertTrue(typed.all { it == '\u0000' })

        session.lock()
        repeat(5) {
            viewModel.unlock("errada".toCharArray())
            runCurrent()
            assertEquals(R.string.error_wrong_password, viewModel.message)
        }
        assertEquals(30L, viewModel.waitSeconds)
        advanceUntilIdle()
        assertEquals(0L, viewModel.waitSeconds)

        viewModel.unlock("certa".toCharArray())
        advanceUntilIdle()
        assertNull(viewModel.message)
        assertEquals(SessionStatus.UNLOCKED, session.status.value)
    }

    @Test
    fun `segundo toque durante a verificacao e ignorado e zerado`() = runTest(dispatcher) {
        val viewModel = AuthViewModel(session, dispatcher) { KdfParams.MINIMUM }
        viewModel.create("primeira".toCharArray())
        val second = "segunda".toCharArray()
        viewModel.create(second)
        assertTrue(second.all { it == '\u0000' })
        advanceUntilIdle()
        assertEquals(SessionStatus.UNLOCKED, session.status.value)
    }
}
