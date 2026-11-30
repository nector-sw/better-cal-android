package at.sw.bettercalendarm365.data

import android.content.Context
import androidx.work.*
import at.sw.bettercalendarm365.CalendarApplication
import java.util.concurrent.TimeUnit

class CalendarWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as CalendarApplication).repository.sync()
        return Result.success()
    }

    companion object {
        internal val intervals = listOf(0, 15, 30, 60)
        private const val WORK = "calendar-sync"
        private fun prefs(context: Context) = context.getSharedPreferences("sync_settings", Context.MODE_PRIVATE)

        internal fun interval(context: Context): Int =
            prefs(context).getInt("interval_minutes", 30).takeIf { it in intervals } ?: 30

        internal fun setInterval(context: Context, minutes: Int) {
            require(minutes in intervals)
            prefs(context).edit().putInt("interval_minutes", minutes).apply()
            schedule(context)
        }

        fun schedule(context: Context) {
            val minutes = interval(context)
            val manager = WorkManager.getInstance(context)
            if (minutes == 0) {
                manager.cancelUniqueWork(WORK)
                return
            }
            val job = PeriodicWorkRequestBuilder<CalendarWorker>(minutes.toLong(), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, job)
        }
    }
}
