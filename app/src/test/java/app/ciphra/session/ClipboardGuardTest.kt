package app.ciphra.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardGuardTest {
    private class FakeClipboard : SensitiveClipboard {
        var content: String? = null
        override fun put(text: CharArray) {
            content = String(text)
        }

        override fun clear() {
            content = null
        }
    }

    private var now = 0L
    private val clipboard = FakeClipboard()
    private val tasks = FakeTasks()
    private val guard = ClipboardGuard(clipboard, tasks) { now }

    @Test
    fun `limpa ao completar 30 segundos`() {
        guard.copy("segredo".toCharArray())
        assertEquals(30_000L, tasks.scheduled[DelayedTask.CLEAR_CLIPBOARD])
        now += 29_999
        guard.onTimer()
        assertEquals("segredo", clipboard.content)
        now += 1
        guard.onTimer()
        assertNull(clipboard.content)
    }

    @Test
    fun `nova copia reinicia a contagem`() {
        guard.copy("um".toCharArray())
        now += 20_000
        guard.copy("dois".toCharArray())
        now += 10_000
        guard.onTimer()
        assertEquals("dois", clipboard.content)
        now += 20_000
        guard.onTimer()
        assertNull(clipboard.content)
    }

    @Test
    fun `limpa mesmo se o processo morreu depois da copia`() {
        guard.copy("segredo".toCharArray())
        ClipboardGuard(clipboard, tasks) { now }.onTimer()
        assertNull(clipboard.content)
    }
}
