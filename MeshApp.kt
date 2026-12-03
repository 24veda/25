package com.grammesh.app

import android.app.Application
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.grammesh.app.core.ble.BleEngine
import com.grammesh.app.core.database.MeshDatabase
import com.grammesh.app.core.repository.MeshRepository
import com.grammesh.app.core.security.KeyManager
import java.util.concurrent.TimeUnit

/** Manual dependency wiring (no DI library needed for this size). */
class MeshApp : Application() {
    lateinit var keys: KeyManager
    lateinit var db: MeshDatabase
    lateinit var repo: MeshRepository
    lateinit var ble: BleEngine

    override fun onCreate() {
        super.onCreate()
        keys = KeyManager(this)
        db = MeshDatabase.build(this)
        repo = MeshRepository(db.dao(), keys, db)
        ble = BleEngine(this, repo)
        val req = PeriodicWorkRequestBuilder<CleanupWorker>(6, TimeUnit.HOURS).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("gm_cleanup", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

/** Deferred local task: mark expired messages, purge stale relay copies and old logs. Needs no radio. */
class CleanupWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result = try {
        (applicationContext as MeshApp).repo.cleanup(); Result.success()
    } catch (e: Exception) { Result.retry() }
}
