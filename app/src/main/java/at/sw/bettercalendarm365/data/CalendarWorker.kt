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
        fun schedule(context: Context) {
            val job = PeriodicWorkRequestBuilder<CalendarWorker>(30, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("calendar-sync", ExistingPeriodicWorkPolicy.KEEP, job)
        }
    }
}
