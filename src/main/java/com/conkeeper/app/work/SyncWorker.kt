package com.conkeeper.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.conkeeper.app.ConKeeperApp

/**
 * 주기 동기화 작업. CollectorManager에 위임한다.
 * 실패해도 체크포인트 직전까지의 진행은 보존되므로 재시도는 안전한 편이다.
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as ConKeeperApp
        return try {
            app.collectorManager.syncAll()
            Result.success()
        } catch (e: Exception) {
            // 권한 문제(사용자가 권한 취소)는 재시도가 무의미하다.
            if (runAttemptCount >= 2) Result.failure() else Result.retry()
        }
    }
}