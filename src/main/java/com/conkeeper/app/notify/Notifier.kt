package com.conkeeper.app.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.conkeeper.app.MainActivity
import com.conkeeper.app.R
import com.conkeeper.app.data.local.GiftIcon
import com.conkeeper.app.util.DateUtils

/**
 * 알림 전송. 세 채널로 나눈다.
 * - 만료 임박(expiry): 설정에서 고른 시점(30·7·5·3·1일 전, 당일)
 * - 신규 기프티콘(new): 자동 수집 등록 직후
 * - 확인 필요(review): 확인함에 새 후보가 생겼을 때, 하루 한 번
 */
class Notifier(private val context: Context) {

    fun createChannels() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_EXPIRY,
                "만료 임박",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = "만료 전에 알려드려요" }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_NEW,
                "새 기프티콘",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "자동 수집으로 등록된 기프티콘" }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_REVIEW,
                "확인 필요",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "확인함에 올라간 후보" }
        )
    }

    /** 같은 날 만료 알림이 여러 건이면 한 알림으로 묶는다. [tag]로 버킷별 중복 발송을 막는다. */
    fun notifyExpiry(items: List<GiftIcon>, tag: String = "expiry") {
        if (items.isEmpty() || !hasNotificationPermission()) return
        val content = if (items.size == 1) {
            val item = items.first()
            val days = item.expiresOn?.let { DateUtils.daysUntil(it) } ?: 0
            val dayText = when {
                days <= 0 -> "오늘 만료"
                else -> "D-$days"
            }
            "${item.brand} · ${item.productName.ifBlank { "기프티콘" }} — $dayText"
        } else {
            "만료 임박 기프티콘 ${items.size}건"
        }

        val builder = baseBuilder(CHANNEL_EXPIRY, "만료 임박 알림", content)
        val requestCode = items.first().id.hashCode()
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_GIFT_ID, items.first().id)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        builder.setContentIntent(
            PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE)
        )
        post(tag, builder)
    }

    /** 신규 등록 알림. 여러 건이면 한 알림으로 묶는다. */
    fun notifyNewRegistered(items: List<GiftIcon>) {
        if (items.isEmpty() || !hasNotificationPermission()) return
        val content = if (items.size == 1) {
            val item = items.first()
            "${item.productName.ifBlank { "기프티콘" }} 등록됨 · ${sourceLabel(item.sourceType)}"
        } else {
            "새 기프티콘 ${items.size}건이 등록됐어요"
        }
        post("new", baseBuilder(CHANNEL_NEW, "새 기프티콘", content))
    }

    /** 확인 필요 알림. 하루 한 번 묶음으로 보낸다. */
    fun notifyReview(count: Int) {
        if (count <= 0 || !hasNotificationPermission()) return
        post(
            "review",
            baseBuilder(CHANNEL_REVIEW, "확인 필요", "기프티콘인지 확인해야 할 항목 ${count}개"),
        )
    }

    private fun baseBuilder(channelId: String, title: String, content: String): NotificationCompat.Builder {
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(content)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(context, 0, tapIntent, PendingIntent.FLAG_IMMUTABLE)
            )
    }

    private fun post(tag: String, builder: NotificationCompat.Builder) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.notify(tag.hashCode(), builder.build())
        }
    }

    private fun hasNotificationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun sourceLabel(sourceType: String): String = when {
        sourceType == "mms" -> "문자(MMS)"
        sourceType.startsWith("media:") -> "갤러리"
        sourceType == "share" -> "공유하기"
        else -> "직접 추가"
    }

    companion object {
        const val CHANNEL_EXPIRY = "expiry"
        const val CHANNEL_NEW = "new_gifticon"
        const val CHANNEL_REVIEW = "review"
    }
}