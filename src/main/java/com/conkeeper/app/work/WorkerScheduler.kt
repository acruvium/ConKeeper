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
        // 처음 설치 시에만 기본값(6시간)으로 예약한다. 이미 예약돼 있으면 사용자가 고른 간격을
        // 덮어쓰지 않도록 KEEP을 쓰고, 간격 변경은 설정 화면의 rescheduleSync가 맡는다.
        wm.enqueueUniquePeriodicWork(
            SYNC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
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

    /**
     * 남은 항목을 이어서 훑을 1회 작업 예약. 실행 중인 SyncWorker가 스스로 부르므로
     * REPLACE(자기 자신 취소)·KEEP(예약 안 됨) 대신 현재 작업 뒤에 붙인다.
     */
    fun continueSync(context: Context, delayMinutes: Long) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "conkeeper.sync.continue",
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
                .build(),
        )
    }

    /** 온보딩 완료 직후 첫 스캔(전체 기간) 예약. */
    fun scheduleFirstSync(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "conkeeper.sync.first",
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().build(),
        )
    }
}