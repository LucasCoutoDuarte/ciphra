package app.ciphra.storage

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Operações de disco, separadas para que os testes simulem falhas em cada passo. */
interface FileOps {
    fun writeAndSync(file: File, bytes: ByteArray)
    fun read(file: File): ByteArray
    fun moveAtomically(from: File, to: File)
    fun syncDirectory(directory: File)
}

object DiskFileOps : FileOps {
    override fun writeAndSync(file: File, bytes: ByteArray) {
        FileOutputStream(file).use {
            it.write(bytes)
            it.fd.sync()
        }
    }

    override fun read(file: File): ByteArray = file.readBytes()

    override fun moveAtomically(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    override fun syncDirectory(directory: File) {
        FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
    }
}

/** Troca o conteúdo por inteiro ou não troca nada. */
class AtomicFile(private val target: File, private val ops: FileOps = DiskFileOps) {

    private val temporary = File(target.path + ".tmp")

    val exists: Boolean get() = target.exists()

    /** Um temporário que sobrou de uma queda nunca é promovido: pode estar incompleto. */
    fun read(maxBytes: Long): ByteArray {
        temporary.delete()
        if (target.length() > maxBytes) throw IOException("Arquivo acima do tamanho permitido")
        return ops.read(target)
    }

    /** [verify] recebe os bytes relidos do disco e deve lançar exceção se estiverem inválidos. */
    fun write(bytes: ByteArray, verify: (ByteArray) -> Unit = {}) {
        try {
            ops.writeAndSync(temporary, bytes)
            val written = ops.read(temporary)
            if (!written.contentEquals(bytes)) throw IOException("O disco devolveu dados diferentes")
            verify(written)
            ops.moveAtomically(temporary, target)
        } catch (e: Throwable) {
            temporary.delete()
            throw e
        }
        try {
            ops.syncDirectory(target.absoluteFile.parentFile!!)
        } catch (_: IOException) {
            // O arquivo novo já está no lugar e íntegro. Falhar aqui faria o app achar que não gravou.
        }
    }
}
