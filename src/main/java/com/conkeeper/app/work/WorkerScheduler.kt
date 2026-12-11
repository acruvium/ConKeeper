package com.conkeeper.app.work

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * 주기 작업 예약.
 * - 동기화: 설정한 간격(1·3·6·12·24시간)마다
 * - 만료 점검: 하루 1회
 */
object WorkerScheduler {

    private const val SYNC_WORK = "conkeeper.sync"
    private const val EXPIRY_WORK = "conkeeper.expiry_check"

    /** 앱 시작 시 호출. 설정 화면에서 간격을 바꾸면 [rescheduleSync]를 다시 부른다. */
    fun scheduleAll(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(
            EXPIRY_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ExpiryCheckWorker>(1, TimeUnit.DAYS).build(),
        )
        // 간격은 비동기 설정이므로 기본값(6시간)으로 먼저 예약하고,
        // SettingsStore 변경 감지 시 rescheduleSync로 갱신한다.
        wm.enqueueUniquePeriodicWork(
            SYNC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).build(),
        )
    }

    /** 갱신 주기 변경 시 호출. */
    fun rescheduleSync(context: Context, intervalHours: Long) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            SYNC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<SyncWorker>(intervalHours, TimeUnit.HOURS).build(),
        )
    }

    /** "지금 동기화" 버튼. 즉시 1회 실행을 예약한다. */
    fun runNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "conkeeper.sync.now",
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().build(),
        )
    }

    /** 온보딩 완료 직후 첫 스캔 예약. */
    fun scheduleFirstSync(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "conkeeper.sync.first",
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().build(),
        )
    }
}