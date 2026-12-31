package app.ciphra.session

import app.ciphra.crypto.KEY_BYTES
import app.ciphra.crypto.Kdf
import app.ciphra.crypto.KdfParams
import app.ciphra.storage.BootClock
import app.ciphra.storage.FaultyOps
import app.ciphra.storage.UnlockThrottle
import app.ciphra.storage.VaultCodec
import app.ciphra.storage.VaultStore
import app.ciphra.storage.WrappedKeyFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class FakeTasks : DelayedTasks {
    val scheduled = mutableMapOf<DelayedTask, Long>()

    override fun schedule(task: DelayedTask, delayMillis: Long) {
        scheduled[task] = delayMillis
    }

    override fun cancel(task: DelayedTask) {
        scheduled -= task
    }
}

class VaultSessionTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var now = 1_000_000L
    private var timeout = 60_000L
    private val tasks = FakeTasks()
    private val ops = FaultyOps()
    private val deks = mutableListOf<ByteArray>()
    private var duringKdf: () -> Unit = {}
    private var keyDeletions = 0
    private lateinit var session: VaultSession
    private lateinit var biometricFile: WrappedKeyFile

    private val clock = object : BootClock {
        override fun elapsedMillis() = now
        override fun bootCount() = 1
    }
    private val kdf = Kdf { password, salt, _ ->
        duringKdf()
        MessageDigest.getInstance("SHA-256").digest(password + salt)
    }
    private val random = object : SecureRandom() {
        override fun nextBytes(bytes: ByteArray) {
            super.nextBytes(bytes)
            if (bytes.size == KEY_BYTES) deks += bytes
        }
    }

    @Before
    fun setUp() {
        session = newSession()
    }

    /** Equivale a reabrir o app. */
    private fun newSession(): VaultSession {
        biometricFile = WrappedKeyFile(File(folder.root, "bio.cph"))
        return VaultSession(
            VaultStore(File(folder.root, "vault.cph"), kdf, random),
            UnlockThrottle(File(folder.root, "attempts.cph"), clock, ops),
            biometricFile,
            tasks,
            { now },
            { timeout },
            { keyDeletions++ },
        )
    }

    private fun password(text: String = "senha correta") = text.toCharArray()
    private fun create() = assertEquals(UnlockResult.Success, session.create(password(), KdfParams.MINIMUM))
    private fun unlock(text: String = "senha correta") = session.unlock(password(text))
    private fun isWiped(bytes: ByteArray) = bytes.all { it == 0.toByte() }

    @Test
    fun `cria, bloqueia zerando a DEK e desbloqueia`() {
        assertEquals(SessionStatus.NO_VAULT, session.status.value)
        create()
        assertEquals(SessionStatus.UNLOCKED, session.status.value)
        assertFalse(isWiped(deks.single()))
        session.lock()
        assertEquals(SessionStatus.LOCKED, session.status.value)
        assertTrue(isWiped(deks.single()))
        assertEquals(UnlockResult.Success, unlock())
        assertEquals(SessionStatus.UNLOCKED, session.status.value)
    }

    @Test
    fun `bloqueia exatamente ao completar o tempo em segundo plano`() {
        create()
        session.onBackground()
        assertEquals(60_000L, tasks.scheduled[DelayedTask.LOCK])
        now += 59_999
        session.onTimer()
        assertEquals(SessionStatus.UNLOCKED, session.status.value)
        now += 1
        session.onTimer()
        assertEquals(SessionStatus.LOCKED, session.status.value)
        assertTrue(isWiped(deks.single()))
    }

    @Test
    fun `voltar antes do tempo cancela o bloqueio`() {
        create()
        session.onBackground()
        now += 30_000
        session.onForeground()
        assertTrue(tasks.scheduled.isEmpty())
        now += 600_000
        session.onTimer()
        assertEquals(SessionStatus.UNLOCKED, session.status.value)
    }

    @Test
    fun `se os temporizadores nao dispararem, a volta ao app bloqueia`() {
        create()
        session.onBackground()
        now += 60_000
        session.onForeground()
        assertEquals(SessionStatus.LOCKED, session.status.value)
    }

    @Test
    fun `tempo configuravel, inclusive imediato`() {
        create()
        timeout = 300_000
        session.onBackground()
        assertEquals(300_000L, tasks.scheduled[DelayedTask.LOCK])
        now += 299_999
        session.onForeground()
        assertEquals(SessionStatus.UNLOCKED, session.status.value)
        timeout = 0
        session.onBackground()
        assertEquals(SessionStatus.LOCKED, session.status.value)
    }

    @Test
    fun `bloqueio durante a verificacao da senha descarta o desbloqueio`() {
        create()
        session.lock()
        duringKdf = { session.lock() } // tela desligada enquanto o Argon2id roda
        assertEquals(UnlockResult.Interrupted, unlock())
        assertEquals(SessionStatus.LOCKED, session.status.value)
    }

    @Test
    fun `bloqueio durante a criacao mantem o cofre criado e fechado`() {
        duringKdf = { session.lock() }
        assertEquals(UnlockResult.Interrupted, session.create(password(), KdfParams.MINIMUM))
        assertEquals(SessionStatus.LOCKED, session.status.value)
        assertTrue(isWiped(deks.single()))
        duringKdf = {}
        assertEquals(UnlockResult.Success, unlock())
    }

    @Test
    fun `backoff bloqueia ate a senha certa e sobrevive a reabertura`() {
        create()
        session.lock()
        repeat(5) { assertEquals(UnlockResult.WrongPassword, unlock("errada")) }
        session = newSession()
        var derivations = 0
        duringKdf = { derivations++ }
        assertEquals(30_000L, session.remainingWaitMillis())
        assertEquals(UnlockResult.MustWait, unlock())
        assertEquals("a senha nem chega a ser testada", 0, derivations)
        now += 30_000
        assertEquals(UnlockResult.Success, unlock())
        session.lock()
        repeat(4) { assertEquals(UnlockResult.WrongPassword, unlock("errada")) }
        assertEquals(0L, session.remainingWaitMillis())
    }

    @Test
    fun `sem gravar a tentativa, a senha nao e testada`() {
        create()
        session.lock()
        ops.failAt = FaultyOps.Step.HALF_WRITE
        assertEquals(UnlockResult.StorageError, unlock())
        assertEquals(SessionStatus.LOCKED, session.status.value)
    }

    @Test
    fun `senha recebida e zerada em todos os caminhos`() {
        create()
        session.lock()
        val attempts = List(7) { password("errada") }
        attempts.forEach(session::unlock)
        assertTrue(attempts.all { chars -> chars.all { it == '\u0000' } })
    }

    // O Keystore não existe na JVM; uma chave AES comum faz o papel dele.
    private val hardwareKey = SecretKeySpec(ByteArray(32) { 7 }, "AES")
    private fun encryptCipher() = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, hardwareKey) }
    private fun decryptCipher(key: SecretKeySpec = hardwareKey) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, session.biometricNonce()))
    }

    @Test
    fun `biometria desbloqueia sem a senha e nao grava a DEK em claro`() {
        create()
        val dek = deks.single().copyOf()
        assertTrue(session.enableBiometrics(encryptCipher()))
        val stored = File(folder.root, "bio.cph").readBytes()
        assertEquals(62, stored.size)
        assertFalse(stored.toList().windowed(KEY_BYTES).contains(dek.toList()))
        session.lock()
        session = newSession()
        assertTrue(session.biometricEnabled.value)
        assertEquals(UnlockResult.Success, session.unlockWithBiometrics(decryptCipher()))
        assertEquals(SessionStatus.UNLOCKED, session.status.value)
    }

    @Test
    fun `chave biometrica errada desativa a biometria e a senha continua valendo`() {
        create()
        session.enableBiometrics(encryptCipher())
        session.lock()
        val wrongKey = SecretKeySpec(ByteArray(32) { 8 }, "AES")
        assertEquals(UnlockResult.BiometricsInvalid, session.unlockWithBiometrics(decryptCipher(wrongKey)))
        assertFalse(session.biometricEnabled.value)
        assertFalse(biometricFile.exists)
        assertEquals(1, keyDeletions)
        assertEquals(SessionStatus.LOCKED, session.status.value)
        assertEquals(UnlockResult.Success, unlock())
    }

    @Test
    fun `biometria nao pode ser ativada com o cofre bloqueado`() {
        create()
        session.lock()
        assertFalse(session.enableBiometrics(encryptCipher()))
        assertFalse(biometricFile.exists)
        assertNull(session.biometricNonce())
    }

    @Test
    fun `AAD da biometria depende do cofre`() {
        val ids = List(2) { java.util.UUID.randomUUID() }
        assertFalse(VaultCodec.biometricAad(ids[0]).contentEquals(VaultCodec.biometricAad(ids[1])))
    }
}
