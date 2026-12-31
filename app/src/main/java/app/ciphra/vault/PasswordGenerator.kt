package app.ciphra.vault

import app.ciphra.crypto.wipe
import java.security.SecureRandom

enum class CharacterSet(val characters: String) {
    LOWERCASE("abcdefghijklmnopqrstuvwxyz"),
    UPPERCASE("ABCDEFGHIJKLMNOPQRSTUVWXYZ"),
    DIGITS("0123456789"),
    SYMBOLS("!@#$%&*()-_=+[]{};:,.?/"),
}

class PasswordGenerator(private val random: SecureRandom = SecureRandom()) {

    /**
     * Sorteia cada posição de forma uniforme e recomeça se faltar algum conjunto. Assim, todas as
     * senhas válidas são igualmente prováveis, sem posições previsíveis. Quem chama deve zerar o resultado.
     */
    fun generate(length: Int, sets: Set<CharacterSet>): CharArray {
        require(length in MIN_LENGTH..MAX_LENGTH) { "Comprimento fora dos limites" }
        require(sets.isNotEmpty()) { "Escolha ao menos um conjunto de caracteres" }
        val alphabet = sets.joinToString("") { it.characters }
        val password = CharArray(length)
        while (true) {
            // nextInt com limite não tem o viés do resto da divisão.
            for (i in password.indices) password[i] = alphabet[random.nextInt(alphabet.length)]
            if (sets.all { set -> password.any { it in set.characters } }) return password
            password.wipe()
        }
    }

    companion object {
        const val MIN_LENGTH = 8
        const val MAX_LENGTH = 64
        const val DEFAULT_LENGTH = 20
    }
}
