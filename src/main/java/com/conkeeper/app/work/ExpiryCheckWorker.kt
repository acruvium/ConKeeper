package com.conkeeper.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.conkeeper.app.ConKeeperApp
import com.conkeeper.app.data.local.GiftIcon
import com.conkeeper.app.util.DateUtils
import kotlinx.coroutines.flow.first

/**
 * 만료 점검 작업(하루 1회).
 * - 유효기간이 지난 사용 가능 항목은 "만료" 상태로 바꾼다.
 * - 설정에서 고른 시점(30·7·5·3·1일 전, 당일) 항목에 알림을 보낸다.
 * - 이미 알린 "아이디:유효기간:남은 일수" 조합은 [SettingsStore] 기록으로 건너뛴다.
 */
class ExpiryCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as ConKeeperApp
        val settings = app.settingsStore
        val current = settings.settingsFlow.first()
        val notifyDays = current.notifyDays.mapNotNull { it.toIntOrNull() }.toSet()
        val notified = settings.getExpiryNotified()
        val today = DateUtils.todayEpochDay()

        val available = app.database.giftIconDao().getAvailable()
        val toNotify = mutableListOf<GiftIcon>()
        val notifiedKeys = mutableListOf<String>()

        for (item in available) {
            val expiresOn = item.expiresOn ?: continue
            val days = expiresOn - today
            if (days < 0) {
                // 유효기간이 지났으면 "만료" 상태로 전환
                app.database.giftIconDao().setStatus(item.id, GiftIcon.STATUS_EXPIRED, null)
                continue
            }
            if (days > 30 || days.toInt() !in notifyDays) continue
            // 남은 일수까지 넣어야 30일 전 알림 뒤에도 7·5·3·1일 전, 당일 알림이 나간다.
            val key = "${item.id}:$expiresOn:$days"
            if (key in notified) continue
            toNotify += item
            notifiedKeys += key
        }

        if (toNotify.isNotEmpty()) {
            // 남은 일수 버킷별로 묶어서 알림
            val grouped = toNotify.groupBy { (it.expiresOn ?: today) - today }
            for ((days, items) in grouped) {
                app.notifier.notifyExpiry(items, tag = "expiry_$days")
            }
            settings.addExpiryNotified(notifiedKeys)
        }
        return Result.success()
    }
}