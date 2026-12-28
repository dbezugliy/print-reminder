package com.printreminder.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.printreminder.app.core.AppState
import com.printreminder.app.core.JobState
import com.printreminder.app.core.Planner
import kotlinx.coroutines.launch

/** An exact alarm for the next ticket, plus a Wi-Fi retry job while anything is overdue. Neither when background printing is off. */
object Scheduler {
    private const val RETRY = 1
    private const val FIVE_MINUTES = 5 * 60_000L

    fun reschedule(app: App, state: AppState = app.store.state.value) {
        val now = System.currentTimeMillis()
        val pending = state.tickets.flatMap { it.jobs }.filter { it.state == JobState.PENDING }
        val alarms = app.getSystemService(AlarmManager::class.java)
        val fire = PendingIntent.getBroadcast(app, 0, Intent(app, AlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (!state.settings.background) {
            alarms.cancel(fire)
            app.getSystemService(JobScheduler::class.java).cancel(RETRY)
            return
        }
        val next = pending.filter { it.dueAt > now }.minOfOrNull { it.dueAt }
        when {
            next == null -> alarms.cancel(fire)
            alarms.canScheduleExactAlarms() -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, fire)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, fire)
        }
        if (pending.any { it.dueAt <= now }) retryLater(app)
    }

    /** Runs once Wi-Fi is available again, then every few minutes until the printer answers. */
    fun retryLater(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(RETRY) != null) return
        jobs.schedule(JobInfo.Builder(RETRY, ComponentName(context, RetryJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setMinimumLatency(60_000)
            .setBackoffCriteria(FIVE_MINUTES, JobInfo.BACKOFF_POLICY_LINEAR)
            .setPersisted(true).build())
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            context.startForegroundService(Intent(context, PrintService::class.java))
        } catch (e: IllegalStateException) {
            Log.w("AlarmReceiver", "Foreground start refused, using the retry job", e)
            Scheduler.retryLater(context)
        }
    }
}

/** After a reboot, app update or clock change. App.onCreate has already re-armed the alarm by now. */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) {
            // All-day tickets follow the local day; replan them for the new zone at the next sync.
            val done = goAsync()
            app.scope.launch {
                try {
                    CalendarSync.run(app)
                    app.store.update { s -> s.copy(tickets = s.tickets.map { Planner.plan(it, System.currentTimeMillis(), s.settings.allDayMinutes) }) }
                } finally { done.finish() }
            }
        }
        Scheduler.reschedule(app)
    }
}

/** Keeps the phone awake and online for the few seconds a scheduled print takes. */
class PrintService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = NotificationCompat.Builder(this, CHANNEL_WORK).setSmallIcon(R.drawable.ic_print).setContentTitle("Printing ticket").build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
        ServiceCompat.startForeground(this, 99, n, type)
        app.scope.launch {
            try { app.engine.runDue() } finally {
                Scheduler.reschedule(app)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) = stopSelf()
}

class RetryJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        app.scope.launch {
            val again = try { app.engine.runDue().waiting != null } catch (e: Exception) { Log.e("RetryJob", "Print failed", e); true }
            jobFinished(params, again)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
