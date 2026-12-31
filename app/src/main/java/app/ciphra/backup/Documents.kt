package app.ciphra.backup

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.SyncFailedException

/** Arquivos escolhidos pela pessoa no seletor do sistema. Todo erro vira IOException. */
interface Documents {
    /** Grava e relê para confirmar. */
    fun write(uri: String, bytes: ByteArray)
    fun read(uri: String): ByteArray
}

class SafDocuments(private val resolver: ContentResolver) : Documents {

    override fun write(uri: String, bytes: ByteArray) = translatingErrors {
        // "wt" apaga o conteúdo anterior; sem isso, sobraria o final de um arquivo maior.
        val descriptor = resolver.openFileDescriptor(Uri.parse(uri), "wt") ?: throw IOException("Sem acesso ao arquivo")
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use {
            it.write(bytes)
            try {
                it.fd.sync()
            } catch (_: SyncFailedException) {
                // Provedores em nuvem entregam um canal sem fsync. A releitura abaixo ainda confere.
            }
        }
        if (!read(uri).contentEquals(bytes)) throw IOException("O arquivo gravado não confere")
    }

    override fun read(uri: String): ByteArray = translatingErrors {
        val stream = resolver.openInputStream(Uri.parse(uri)) ?: throw IOException("Sem acesso ao arquivo")
        stream.use { it.readLimited(BackupCodec.MAX_FILE_BYTES) }
    }

    /** Provedores de terceiros lançam exceções variadas. */
    private fun <T> translatingErrors(block: () -> T): T = try {
        block()
    } catch (e: RuntimeException) {
        throw IOException("Falha no provedor de arquivos", e)
    }
}

/** Um arquivo enorme é recusado antes de ocupar a memória. */
internal fun InputStream.readLimited(maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) return out.toByteArray()
        if (out.size() + read > maxBytes) throw InvalidBackupException("Arquivo grande demais")
        out.write(buffer, 0, read)
    }
}
