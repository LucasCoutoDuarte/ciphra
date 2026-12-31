package app.ciphra.crypto

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

data class KdfParams(val memoryKiB: Int, val iterations: Int, val parallelism: Int) {

    /** Os limites evitam tanto parâmetros fracos quanto um arquivo malicioso que esgote a memória. */
    val isAcceptable: Boolean
        get() = memoryKiB in MIN_MEMORY_KIB..MAX_MEMORY_KIB &&
            iterations in MIN_ITERATIONS..MAX_ITERATIONS &&
            parallelism in 1..MAX_PARALLELISM

    companion object {
        const val MIN_MEMORY_KIB = 19_456
        const val MAX_MEMORY_KIB = 262_144
        const val MIN_ITERATIONS = 2
        const val MAX_ITERATIONS = 10
        const val MAX_PARALLELISM = 4

        val DEFAULT = KdfParams(65_536, 3, 1)
        val MINIMUM = KdfParams(MIN_MEMORY_KIB, MIN_ITERATIONS, 1)

        private const val TARGET_MILLIS = 2_000L
        private val CANDIDATES = listOf(DEFAULT, KdfParams(65_536, 2, 1), KdfParams(47_104, 2, 1), MINIMUM)

        /** Escolhe o conjunto mais forte que cabe no tempo alvo, sem descer do mínimo. */
        fun calibrate(measureMillis: (KdfParams) -> Long): KdfParams =
            CANDIDATES.dropLast(1).firstOrNull { measureMillis(it) <= TARGET_MILLIS } ?: MINIMUM
    }
}

fun interface Kdf {
    /** Devolve uma chave de 32 bytes. Quem chama deve zerá-la. */
    fun derive(password: ByteArray, salt: ByteArray, params: KdfParams): ByteArray
}

object Argon2idKdf : Kdf {
    override fun derive(password: ByteArray, salt: ByteArray, params: KdfParams): ByteArray {
        require(params.isAcceptable) { "Parâmetros do Argon2id fora dos limites" }
        val generator = Argon2BytesGenerator()
        generator.init(
            Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(params.memoryKiB)
                .withIterations(params.iterations)
                .withParallelism(params.parallelism)
                .withSalt(salt)
                .build(),
        )
        return ByteArray(KEY_BYTES).also { generator.generateBytes(password, it) }
    }
}
