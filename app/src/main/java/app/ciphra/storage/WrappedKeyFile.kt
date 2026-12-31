package app.ciphra.storage

import app.ciphra.crypto.KEY_BYTES
import app.ciphra.crypto.NONCE_BYTES
import app.ciphra.crypto.Sealed
import app.ciphra.crypto.TAG_BYTES
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** DEK cifrada pela chave biométrica do Keystore: versão (2), nonce (12), DEK cifrada + tag (48). */
class WrappedKeyFile(private val path: File, ops: FileOps = DiskFileOps) {
    private val file = AtomicFile(path, ops)

    val exists: Boolean get() = file.exists

    fun read(): Sealed {
        val input = ByteBuffer.wrap(file.read(SIZE.toLong()))
        if (input.remaining() != SIZE || input.short.toInt() != VERSION) throw IOException("Arquivo biométrico inválido")
        return Sealed(ByteArray(NONCE_BYTES).also(input::get), ByteArray(KEY_BYTES + TAG_BYTES).also(input::get))
    }

    fun write(key: Sealed) {
        require(key.nonce.size == NONCE_BYTES && key.ciphertext.size == KEY_BYTES + TAG_BYTES)
        file.write(ByteBuffer.allocate(SIZE).putShort(VERSION.toShort()).put(key.nonce).put(key.ciphertext).array())
    }

    fun delete() {
        path.delete()
    }

    private companion object {
        const val VERSION = 1
        const val SIZE = 2 + NONCE_BYTES + KEY_BYTES + TAG_BYTES
    }
}
