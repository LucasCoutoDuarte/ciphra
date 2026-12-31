package app.ciphra.session

import app.ciphra.crypto.KdfParams
import app.ciphra.storage.BootClock
import app.ciphra.storage.FaultyOps
import app.ciphra.storage.UnlockThrottle
import app.ciphra.storage.VaultStore
import app.ciphra.storage.WrappedKeyFile
import java.io.File
import java.security.MessageDigest

/** Sessão real sobre uma pasta temporária, com KDF rápido e falhas de disco simuláveis. */
class SessionFixture(private val folder: File) {
    val ops = FaultyOps()
    val vaultFile = File(folder, "vault.cph")
    val session = open()

    fun open() = VaultSession(
        VaultStore(vaultFile, { p, s, _ -> MessageDigest.getInstance("SHA-256").digest(p + s) }, ops = ops),
        UnlockThrottle(
            File(folder, "attempts.cph"),
            object : BootClock {
                override fun elapsedMillis() = 1_000_000L
                override fun bootCount() = 1
            },
        ),
        WrappedKeyFile(File(folder, "bio.cph")),
        FakeTasks(),
        { 1_000_000L },
        { 60_000 },
        {},
    )

    fun create() = check(session.create("mestra".toCharArray(), KdfParams.MINIMUM) == UnlockResult.Success)
    fun unlock(target: VaultSession = session) = check(target.unlock("mestra".toCharArray()) == UnlockResult.Success)
}
