package app.ciphra.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordGeneratorTest {
    private val generator = PasswordGenerator()
    private val all = CharacterSet.entries.toSet()

    @Test
    fun `respeita comprimento e conjuntos em todas as combinacoes`() {
        for (mask in 1 until (1 shl all.size)) {
            val sets = CharacterSet.entries.filterIndexed { i, _ -> mask shr i and 1 == 1 }.toSet()
            for (length in listOf(PasswordGenerator.MIN_LENGTH, 20, PasswordGenerator.MAX_LENGTH)) {
                val password = generator.generate(length, sets)
                assertEquals(length, password.size)
                assertTrue(password.all { char -> sets.any { char in it.characters } })
                assertTrue("falta um conjunto", sets.all { set -> password.any { it in set.characters } })
            }
        }
    }

    @Test
    fun `recusa opcoes invalidas`() {
        assertThrows(IllegalArgumentException::class.java) { generator.generate(7, all) }
        assertThrows(IllegalArgumentException::class.java) { generator.generate(65, all) }
        assertThrows(IllegalArgumentException::class.java) { generator.generate(20, emptySet()) }
    }

    @Test
    fun `nao repete senhas`() {
        assertEquals(5_000, List(5_000) { String(generator.generate(20, all)) }.toSet().size)
    }

    @Test
    fun `distribuicao uniforme dentro do conjunto`() {
        val counts = IntArray(10)
        repeat(5_000) { generator.generate(20, setOf(CharacterSet.DIGITS)).forEach { counts[it - '0']++ } }
        val expected = 10_000.0
        val chiSquare = counts.sumOf { (it - expected) * (it - expected) / expected }
        // 9 graus de liberdade: passar de 45 ao acaso tem chance menor que 1 em 1 milhão.
        assertTrue("qui-quadrado $chiSquare", chiSquare < 45)
    }

    @Test
    fun `conjuntos nao tem caracteres repetidos`() {
        val characters = all.joinToString("") { it.characters }
        assertEquals(characters.length, characters.toSet().size)
    }
}
