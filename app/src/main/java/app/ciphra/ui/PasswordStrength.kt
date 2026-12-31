package app.ciphra.ui

import kotlin.math.log2

enum class StrengthLevel { WEAK, FAIR, GOOD, STRONG }

data class PasswordStrength(val bits: Double, val level: StrengthLevel, val acceptableAsMaster: Boolean)

/**
 * Estimativa local e conservadora, sem dicionário completo. Trechos previsíveis (palavras, sequências,
 * repetições) valem pouco, então ela tende a subestimar senhas aleatórias só de letras.
 */
object PasswordStrengthMeter {
    const val MIN_MASTER_LENGTH = 10
    private const val FAIR_BITS = 40.0
    private const val GOOD_BITS = 60.0
    private const val STRONG_BITS = 80.0

    private const val PREDICTABLE_BITS = 1.0
    private const val COMMON_WORD_BITS = 8.0
    private const val WORD_LETTER_BITS = 2.6
    private const val WORD_MIN_LENGTH = 4

    private val COMMON = listOf(
        "password", "senha", "admin", "welcome", "bemvindo", "brasil", "flamengo", "corinthians", "palmeiras",
        "iloveyou", "teamo", "amor", "jesus", "deus", "familia", "monkey", "dragon", "master", "mestra", "letmein",
        "football", "futebol", "login", "qwerty", "ciphra", "cofre", "secret", "segredo", "mudar",
    )
    private val KEYBOARD_ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm", "1234567890")

    fun estimate(password: CharArray): PasswordStrength {
        val bits = bits(password)
        val level = when {
            bits < FAIR_BITS -> StrengthLevel.WEAK
            bits < GOOD_BITS -> StrengthLevel.FAIR
            bits < STRONG_BITS -> StrengthLevel.GOOD
            else -> StrengthLevel.STRONG
        }
        return PasswordStrength(bits, level, password.size >= MIN_MASTER_LENGTH && level != StrengthLevel.WEAK)
    }

    private fun bits(password: CharArray): Double {
        val perCharacter = log2(poolSize(password).toDouble().coerceAtLeast(2.0))
        var total = 0.0
        var index = 0
        while (index < password.size) {
            val common = commonWordAt(password, index)
            if (common > 0) {
                total += COMMON_WORD_BITS
                index += common
                continue
            }
            val run = letterRunAt(password, index)
            if (run >= WORD_MIN_LENGTH) {
                for (i in index until index + run) {
                    total += if (isPredictable(password, i)) PREDICTABLE_BITS else WORD_LETTER_BITS
                }
                index += run
                continue
            }
            total += if (isPredictable(password, index)) PREDICTABLE_BITS else perCharacter
            index++
        }
        return total
    }

    private fun poolSize(password: CharArray): Int {
        var size = 0
        if (password.any { it in 'a'..'z' }) size += 26
        if (password.any { it in 'A'..'Z' }) size += 26
        if (password.any { it in '0'..'9' }) size += 10
        if (password.any { it.code in 32..126 && !it.isLetterOrDigit() }) size += 33
        if (password.any { it.code > 126 }) size += 60
        return size
    }

    private fun commonWordAt(password: CharArray, start: Int): Int =
        COMMON.filter { word ->
            start + word.length <= password.size && word.indices.all { plain(password[start + it]) == word[it] }
        }.maxOfOrNull { it.length } ?: 0

    /** Desfaz trocas comuns, como "s3nh@". */
    private fun plain(char: Char): Char = when (val lower = char.lowercaseChar()) {
        '@', '4' -> 'a'
        '3' -> 'e'
        '1', '!' -> 'i'
        '0' -> 'o'
        '$', '5' -> 's'
        else -> lower
    }

    /** Para antes de uma palavra comum, que é avaliada separadamente. */
    private fun letterRunAt(password: CharArray, start: Int): Int {
        var end = start
        while (end < password.size && password[end].isLetter() && commonWordAt(password, end) == 0) {
            if (end > start && password[end].isUpperCase() && !password[end - 1].isUpperCase()) break
            end++
        }
        return end - start
    }

    private fun isPredictable(password: CharArray, index: Int): Boolean {
        if (index == 0) return false
        val previous = password[index - 1].lowercaseChar()
        val current = password[index].lowercaseChar()
        val step = current - previous
        if (step in -1..1 && previous.isLetterOrDigit()) return true
        if (step == 0) return true
        return KEYBOARD_ROWS.any { row ->
            val position = row.indexOf(previous)
            position >= 0 && (row.getOrNull(position + 1) == current || row.getOrNull(position - 1) == current)
        }
    }
}
