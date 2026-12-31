package app.ciphra

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import app.ciphra.backup.BackupService
import app.ciphra.session.AndroidDelayedTasks
import app.ciphra.session.AndroidSensitiveClipboard
import app.ciphra.session.BiometricKey
import app.ciphra.session.ClipboardGuard
import app.ciphra.session.DelayedTask
import app.ciphra.session.Settings
import app.ciphra.session.VaultSession
import app.ciphra.storage.AndroidBootClock
import app.ciphra.storage.UnlockThrottle
import app.ciphra.storage.VaultStore
import app.ciphra.storage.WrappedKeyFile
import app.ciphra.vault.VaultRepository
import java.io.File

/** Monta as dependências à mão e liga o ciclo de vida do app ao bloqueio. */
class CiphraApp : Application() {
    lateinit var settings: Settings
        private set
    lateinit var session: VaultSession
        private set
    lateinit var biometricKey: BiometricKey
        private set
    lateinit var backup: BackupService
        private set
    lateinit var repository: VaultRepository
        private set
    lateinit var clipboard: ClipboardGuard
        private set

    override fun onCreate() {
        super.onCreate()
        val tasks = AndroidDelayedTasks(this, ::runDelayed)
        settings = Settings(this)
        biometricKey = BiometricKey(this)
        session = VaultSession(
            store = VaultStore(File(noBackupFilesDir, "vault.cph")),
            throttle = UnlockThrottle(File(noBackupFilesDir, "attempts.cph"), AndroidBootClock(this)),
            biometricFile = WrappedKeyFile(File(noBackupFilesDir, "bio.cph")),
            tasks = tasks,
            elapsedMillis = SystemClock::elapsedRealtime,
            timeoutMillis = { settings.lockTimeoutSeconds * 1_000L },
            deleteBiometricKey = { biometricKey.delete() },
        )
        clipboard = ClipboardGuard(AndroidSensitiveClipboard(this), tasks, SystemClock::elapsedRealtime)
        repository = VaultRepository(session, System::currentTimeMillis)
        backup = BackupService(session)
        registerActivityLifecycleCallbacks(WindowGuard())
        registerReceiver(ScreenOffReceiver(), IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    fun runDelayed(task: DelayedTask) = when (task) {
        DelayedTask.LOCK -> session.onTimer()
        DelayedTask.CLEAR_CLIPBOARD -> clipboard.onTimer()
    }

    private inner class ScreenOffReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = session.lock()
    }

    /** Protege toda janela criada pelo app, inclusive as que surgirem nos próximos ciclos. */
    private inner class WindowGuard : ActivityLifecycleCallbacks {
        private var started = 0

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(false)
            // Evita que outro gerenciador ofereça salvar a senha mestra.
            activity.window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }

        override fun onActivityStarted(activity: Activity) {
            if (started++ == 0) session.onForeground()
        }

        override fun onActivityStopped(activity: Activity) {
            if (--started == 0 && !activity.isChangingConfigurations) session.onBackground()
        }

        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
