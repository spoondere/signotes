package app.signotes.android

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.signotes.platform.AndroidPlatform
import app.signotes.state.AppGraph
import java.util.concurrent.TimeUnit

private const val KEY_ALL = "all"

/** Runs one OneDrive sync with the app closed. Does nothing if sync isn't set up or signed in. */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        AndroidPlatform.init(applicationContext)
        val all = inputData.getBoolean(KEY_ALL, false)
        return if (AppGraph.state.syncOnce(all)) Result.success() else Result.retry()
    }
}

/** Background sync: every 30 minutes on any network, plus once right after leaving the app. */
object BackgroundSync {
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun schedule(ctx: Context) {
        val periodic = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES).setConstraints(online).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("signotes-sync", ExistingPeriodicWorkPolicy.KEEP, periodic)
    }

    /** So edits made just before leaving reach OneDrive even if Android closes the app. */
    fun soon(ctx: Context) {
        val once = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online).setInitialDelay(20, TimeUnit.SECONDS).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("signotes-sync-now", ExistingWorkPolicy.REPLACE, once)
    }

    /** Every constellation (not just the loaded ones), 3 minutes after leaving the app. Cancelled on return. */
    fun allLater(ctx: Context) {
        val once = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online).setInitialDelay(3, TimeUnit.MINUTES)
            .setInputData(Data.Builder().putBoolean(KEY_ALL, true).build()).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("signotes-sync-all", ExistingWorkPolicy.REPLACE, once)
    }

    fun cancelAll(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork("signotes-sync-all")
    }
}
