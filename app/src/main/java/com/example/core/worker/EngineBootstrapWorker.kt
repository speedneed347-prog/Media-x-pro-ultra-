package com.example.core.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.core.engine.EngineBootstrapManager
import com.example.core.engine.SetupConsentState
import com.example.core.runtime.EmbeddedPythonBridge
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import java.util.concurrent.TimeUnit

/**
 * Persistent background worker for automatic core engine setup and periodic update checks.
 * Strictly respects the user's one-time download consent before fetching anything over the network.
 */
class EngineBootstrapWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val verifier = CryptoVerifier()
        val fileStore = EngineFileStore(applicationContext, verifier)
        val bridge = EmbeddedPythonBridge.getInstance(applicationContext)
        val bootstrap = EngineBootstrapManager(
            context = applicationContext,
            fileStore = fileStore,
            verifier = verifier,
            pythonBridge = bridge,
        )

        if (bootstrap.readConsentState() != SetupConsentState.ACCEPTED) {
            return Result.success(
                Data.Builder().putString(KEY_STATUS, "WAITING_CONSENT").build(),
            )
        }

        val outcome = bootstrap.checkAndUpdateEngines { /* progress persisted via logs and prefs */ }
        return outcome.fold(
            onSuccess = { probe ->
                Result.success(
                    Data.Builder()
                        .putString(KEY_STATUS, if (probe.isFullEngineReady) "READY" else "PARTIAL")
                        .putString(KEY_YTDLP_VERSION, probe.ytDlpVersion.orEmpty())
                        .build(),
                )
            },
            onFailure = { err ->
                fileStore.appendEngineLog("BG_SETUP_RETRY: ${err.message}")
                if (runAttemptCount < 2) Result.retry() else Result.failure(
                    Data.Builder().putString(KEY_STATUS, err.message ?: "Setup failed").build(),
                )
            },
        )
    }

    companion object {
        private const val ONE_TIME_WORK_NAME = "mediax_engine_bootstrap_once"
        private const val PERIODIC_WORK_NAME = "mediax_engine_update_check"
        const val KEY_STATUS = "bootstrap_status"
        const val KEY_YTDLP_VERSION = "bootstrap_ytdlp_version"

        fun enqueueOneTimeSetup(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true)
                    .build()
                val req = OneTimeWorkRequestBuilder<EngineBootstrapWorker>()
                    .setConstraints(constraints)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    ONE_TIME_WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    req,
                )
            }
        }

        fun schedulePeriodicUpdateCheck(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()
                val req = PeriodicWorkRequestBuilder<EngineBootstrapWorker>(24, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    req,
                )
            }
        }
    }
}
