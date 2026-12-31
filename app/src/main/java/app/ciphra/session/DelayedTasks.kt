package app.ciphra.session

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.ciphra.CiphraApp

enum class DelayedTask { LOCK, CLEAR_CLIPBOARD }

interface DelayedTasks {
    fun schedule(task: DelayedTask, delayMillis: Long)
    fun cancel(task: DelayedTask)
}

/**
 * Usa dois temporizadores. O Handler é pontual, mas para quando o Android congela o app em segundo
 * plano. O alarme acorda o app congelado, mas o sistema pode atrasá-lo; um alarme exato exigiria
 * permissão. Vale o que disparar primeiro.
 */
class AndroidDelayedTasks(private val context: Context, private val run: (DelayedTask) -> Unit) : DelayedTasks {
    private val handler = Handler(Looper.getMainLooper())
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val callbacks = DelayedTask.entries.associateWith { task ->
        Runnable {
            alarms.cancel(intent(task))
            run(task)
        }
    }

    override fun schedule(task: DelayedTask, delayMillis: Long) {
        cancel(task)
        handler.postDelayed(callbacks.getValue(task), delayMillis)
        alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMillis, intent(task))
    }

    override fun cancel(task: DelayedTask) {
        handler.removeCallbacks(callbacks.getValue(task))
        alarms.cancel(intent(task))
    }

    private fun intent(task: DelayedTask): PendingIntent = PendingIntent.getBroadcast(
        context,
        task.ordinal,
        Intent(context, DelayedTaskReceiver::class.java).setAction(task.name),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class DelayedTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val task = DelayedTask.entries.find { it.name == intent.action } ?: return
        (context.applicationContext as CiphraApp).runDelayed(task)
    }
}
