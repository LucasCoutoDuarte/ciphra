package app.ciphra.vault

import app.ciphra.storage.CorruptVaultException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class CredentialTest {
    private fun data(vararg fields: String) = fields.map { it.toCharArray() }.let {
        CredentialData(it[0], it[1], it[2], it[3], it[4], it[5], 1, 2)
    }

    private val sample get() = data("Banco", "ana", "s3nh\u00e9\uD83D\uDD12", "https://b.co", "linha 1\nlinha 2", "Finan\u00e7as")

    @Test
    fun `ida e volta preserva todos os campos`() {
        val decoded = CredentialCodec.decode(CredentialCodec.encode(sample))
        sample.fields.zip(decoded.fields).forEach { (expected, actual) -> assertArrayEquals(expected, actual) }
        assertEquals(1L, decoded.createdAt)
        assertEquals(2L, decoded.updatedAt)
    }

    @Test
    fun `bytes seguem o formato documentado`() {
        val hex = CredentialCodec.encode(data("T", "u", "p", "", "", "c")).joinToString("") { "%02x".format(it) }
        assertEquals(
            "0001" + "0000000000000001" + "0000000000000002" +
                "0000000154" + "0000000175" + "0000000170" + "00000000" + "00000000" + "0000000163",
            hex,
        )
    }

    @Test
    fun `registro truncado, com sobra ou de outra versao e recusado`() {
        val bytes = CredentialCodec.encode(sample)
        for (size in bytes.indices) {
            assertThrows(CorruptVaultException::class.java) { CredentialCodec.decode(bytes.copyOf(size)) }
        }
        assertThrows(CorruptVaultException::class.java) { CredentialCodec.decode(bytes + 0) }
        assertThrows(CorruptVaultException::class.java) { CredentialCodec.decode(bytes.also { it[1] = 2 }) }
    }

    @Test
    fun `tamanho enorme e UTF-8 invalido sao recusados`() {
        val bytes = CredentialCodec.encode(sample)
        assertThrows(CorruptVaultException::class.java) {
            CredentialCodec.decode(bytes.copyOf().also { it[18] = 0x7F })
        }
        assertThrows(CorruptVaultException::class.java) {
            CredentialCodec.decode(bytes.copyOf().also { it[22] = 0xFF.toByte() })
        }
    }

    @Test
    fun `wipe zera todos os campos`() {
        val data = sample
        data.wipe()
        assertTrue(data.fields.all { field -> field.all { it == '\u0000' } })
    }

    private fun item(title: String, username: String = "", url: String = "", category: String = "") =
        CredentialSummary(UUID.randomUUID(), title, username, url, category)

    @Test
    fun `busca ignora acentos e maiusculas e exige todas as palavras`() {
        val items = listOf(
            item("Cora\u00e7\u00e3o Sa\u00fade", "ana@x.com", category = "Sa\u00fade"),
            item("Banco", "ana", "https://banco.com", "Finan\u00e7as"),
            item("E-mail", "bruno"),
        )
        fun titles(query: String, category: String? = null) = items.search(query, category).map { it.title }
        assertEquals(3, titles("").size)
        assertEquals(3, titles("   ").size)
        assertEquals(listOf("Cora\u00e7\u00e3o Sa\u00fade"), titles("CORACAO"))
        assertEquals(listOf("Banco"), titles("ana banco"))
        assertEquals(listOf("Banco"), titles("banco.com"))
        assertEquals(listOf("Banco"), titles("ana", "Finan\u00e7as"))
        assertEquals(emptyList<String>(), titles("ana inexistente"))
    }
}
