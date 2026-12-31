package app.ciphra.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class UnlockThrottleTest {
    private class FakeClock(var now: Long = 1_000_000, var boot: Int = 7) : BootClock {
        override fun elapsedMillis() = now
        override fun bootCount() = boot
    }

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var file: File
    private val clock = FakeClock()
    private val ops = FaultyOps()

    @Before
    fun setUp() {
        file = File(folder.root, "attempts.cph")
    }

    /** Uma instância nova a cada chamada equivale a encerrar e reabrir o app. */
    private fun throttle() = UnlockThrottle(file, clock, ops)

    private fun fail(times: Int) = repeat(times) {
        clock.now += throttle().remainingMillis()
        assertTrue(throttle().beginAttempt())
    }

    @Test
    fun `atraso cresce em dobro ate uma hora`() {
        assertEquals(
            listOf(0L, 0, 0, 0, 0, 30, 60, 120, 240, 480, 960, 1920, 3600, 3600),
            (0..13).map { UnlockThrottle.delayMillis(it) / 1000 },
        )
        assertEquals(3_600_000L, UnlockThrottle.delayMillis(Int.MAX_VALUE))
    }

    @Test
    fun `quinta falha bloqueia por 30 segundos mesmo reabrindo o app`() {
        fail(5)
        assertEquals(30_000L, throttle().remainingMillis())
        assertFalse(throttle().beginAttempt())
        clock.now += 29_999
        assertFalse(throttle().beginAttempt())
        clock.now += 1
        assertTrue(throttle().beginAttempt())
        assertEquals(60_000L, throttle().remainingMillis())
    }

    @Test
    fun `tentativa bloqueada nao aumenta a espera`() {
        fail(5)
        repeat(10) { assertFalse(throttle().beginAttempt()) }
        assertEquals(30_000L, throttle().remainingMillis())
    }

    @Test
    fun `sucesso zera o contador`() {
        fail(6)
        throttle().onSuccess()
        assertEquals(0L, throttle().remainingMillis())
        fail(4)
        assertEquals(0L, throttle().remainingMillis())
    }

    @Test
    fun `reiniciar o aparelho recomeca a espera`() {
        fail(5)
        clock.boot++
        clock.now = 5_000
        assertEquals(25_000L, throttle().remainingMillis())
        clock.boot++
        clock.now = 0
        assertEquals(30_000L, throttle().remainingMillis())
    }

    @Test
    fun `estado corrompido aplica espera em vez de liberar`() {
        fail(1)
        for (bytes in listOf(ByteArray(0), ByteArray(20), ByteArray(500))) {
            file.writeBytes(bytes)
            assertEquals(30_000L, throttle().remainingMillis())
            assertFalse(throttle().beginAttempt())
            clock.now += 30_000
            assertEquals(0L, throttle().remainingMillis())
        }
    }

    @Test
    fun `sem conseguir gravar, a tentativa nao acontece`() {
        fail(1)
        ops.failAt = FaultyOps.Step.HALF_WRITE
        assertThrows(IOException::class.java) { throttle().beginAttempt() }
    }
}
