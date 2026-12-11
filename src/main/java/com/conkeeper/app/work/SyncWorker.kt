package com.conkeeper.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.conkeeper.app.ConKeeperApp

/**
 * 주기 동기화 작업. CollectorManager에 위임한다.
 * 실패해도 체크포인트 직전까지의 진행은 보존되므로 재시도는 안전한 편이다.
 * 한 번에 다 훑지 못했으면(첫 실행의 전체 기간 스캔 등) 이어서 실행할 작업을 예약해 끝까지 진행한다.
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as ConKeeperApp
        return try {
            val report = app.collectorManager.syncAll()
            when {
                report.hasMore -> WorkerScheduler.continueSync(applicationContext, delayMinutes = 0)
                // 실패 항목은 잠시 뒤 다시 시도한다(재시도 한도에 닿으면 확인함으로 넘어가 진행이 풀린다).
                report.retryPending -> WorkerScheduler.continueSync(applicationContext, RETRY_DELAY_MINUTES)
            }
            Result.success()
        } catch (e: Exception) {
            // 권한 문제(사용자가 권한 취소)는 재시도가 무의미하다.
            if (runAttemptCount >= 2) Result.failure() else Result.retry()
        }
    }

    private companion object {
        const val RETRY_DELAY_MINUTES = 1L
    }
}