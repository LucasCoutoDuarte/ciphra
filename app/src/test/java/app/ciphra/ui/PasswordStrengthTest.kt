package app.ciphra.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordStrengthTest {
    private fun estimate(text: String) = PasswordStrengthMeter.estimate(text.toCharArray())

    @Test
    fun `senhas previsiveis sao fracas mesmo quando longas`() {
        for (text in listOf(
            "", "1234567890", "aaaaaaaaaaaaaaaa", "qwertyuiop", "senha123456", "S3nh@123456", "Password2026",
            "abcdefghijklmnop", "flamengo2026",
        )) {
            assertEquals(text, StrengthLevel.WEAK, estimate(text).level)
            assertFalse(text, estimate(text).acceptableAsMaster)
        }
    }

    @Test
    fun `frase longa e senha aleatoria sao aceitas`() {
        for (text in listOf("cavalo bateria grampo correto", "v7#Kq2!mZp9\$Lx")) {
            assertTrue(text, estimate(text).acceptableAsMaster)
            assertTrue(text, estimate(text).level >= StrengthLevel.GOOD)
        }
    }

    @Test
    fun `senha curta nunca serve como mestra`() {
        assertFalse(estimate("v7#Kq2!mZ").acceptableAsMaster)
    }

    @Test
    fun `acrescentar um caractere aleatorio aumenta a estimativa`() {
        assertTrue(estimate("v7#Kq2!mZp9").bits > estimate("v7#Kq2!mZp").bits)
    }
}
