package com.conkeeper.app.collect

import android.content.Context
import android.net.Uri
import android.provider.Telephony
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** MMS 한 메시지에서 가져온 이미지 파트 후보. */
data class MmsImageCandidate(
    val messageId: Long,
    val partId: Long,
    /** 수신 시각(ms). 체크포인트 기준. */
    val date: Long,
    val threadId: Long,
    val body: String?,
    val mimeType: String,
)

/**
 * 문자(MMS) 증분 수집기.
 * content://mms 와 content://mms/part 에서 이미지 파트(JPEG, PNG, GIF)만 읽는다.
 * 체크포인트: 마지막으로 처리한 메시지의 수신 시각(date)과 _id.
 */
class MmsCollector(private val context: Context) {

    /**
     * 체크포인트 이후의 이미지 파트 후보를 최대 [limit]건 가져온다.
     * 오래된 순서로 정렬되므로 처리 후 마지막 항목이 새 체크포인트가 된다.
     */
    suspend fun fetchAfter(lastDate: Long, lastId: Long, limit: Int): List<MmsImageCandidate> =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver

            // 1) 체크포인트 이후 메시지 목록(오래된 순)
            val messages = mutableListOf<Triple<Long, Long, Long>>() // messageId, date, threadId
            val messageProjection = arrayOf(
                Telephony.Mms._ID,
                Telephony.Mms.DATE,
                Telephony.Mms.THREAD_ID,
            )
            val selection = "${Telephony.Mms.DATE} > ? OR (${Telephony.Mms.DATE} = ? AND ${Telephony.Mms._ID} > ?)"
            val args = arrayOf(lastDate.toString(), lastDate.toString(), lastId.toString())
            runCatching {
                resolver.query(
                    Telephony.Mms.CONTENT_URI,
                    messageProjection,
                    selection,
                    args,
                    "${Telephony.Mms.DATE} ASC, ${Telephony.Mms._ID} ASC",
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(Telephony.Mms._ID)
                    val dateCol = cursor.getColumnIndexOrThrow(Telephony.Mms.DATE)
                    val threadCol = cursor.getColumnIndexOrThrow(Telephony.Mms.THREAD_ID)
                    while (cursor.moveToNext() && messages.size < limit * 3) {
                        messages.add(Triple(cursor.getLong(idCol), cursor.getLong(dateCol), cursor.getLong(threadCol)))
                    }
                }
            }

            val result = mutableListOf<MmsImageCandidate>()
            for ((messageId, date, threadId) in messages) {
                if (result.size >= limit) break

                // 2) 메시지 파트에서 본문과 이미지 파트 찾기
                var body: String? = null
                var imagePartId = -1L
                var imageMime = ""
                val partProjection = arrayOf(
                    Telephony.Mms.Part._ID,
                    Telephony.Mms.Part.CONTENT_TYPE,
                    Telephony.Mms.Part.NAME,
                )
                runCatching {
                    resolver.query(
                        Telephony.Mms.Part.CONTENT_URI,
                        partProjection,
                        "${Telephony.Mms.Part.MSG_ID} = ?",
                        arrayOf(messageId.toString()),
                        null,
                    )?.use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow(Telephony.Mms.Part._ID)
                        val ctCol = cursor.getColumnIndexOrThrow(Telephony.Mms.Part.CONTENT_TYPE)
                        while (cursor.moveToNext()) {
                            val ct = cursor.getString(ctCol) ?: continue
                            if (ct.startsWith("text/plain") && body == null) {
                                body = readPartText(cursor.getLong(idCol))
                            } else if (imagePartId < 0 && IMAGE_MIME_TYPES.any { ct.equals(it, ignoreCase = true) }) {
                                imagePartId = cursor.getLong(idCol)
                                imageMime = ct
                            }
                        }
                    }
                }

                if (imagePartId >= 0) {
                    result.add(
                        MmsImageCandidate(
                            messageId = messageId,
                            partId = imagePartId,
                            date = date,
                            threadId = threadId,
                            body = body,
                            mimeType = imageMime,
                        )
                    )
                }
            }
            result
        }

    /** 이미지 파트 바이트. 실패하면 null. */
    suspend fun readPartBytes(partId: Long): ByteArray? = withContext(Dispatchers.IO) {
        val uri = Uri.withAppendedPath(Telephony.Mms.Part.CONTENT_URI, partId.toString())
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
    }

    /**
     * 발신번호: best effort로 찾는다.
     * 일부 기기에서만 지원되는 content://mms/{id}/addr 을 시도하고, 실패하면 null.
     * 발신번호 점수는 등록 번호 목록이 있을 때만 효력이 있다.
     */
    suspend fun findSender(messageId: Long): String? = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse("content://mms/$messageId/addr")
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val addrCol = cursor.getColumnIndex("address")
                    .takeIf { it >= 0 }
                    ?: return@use null
                if (cursor.moveToFirst()) cursor.getString(addrCol) else null
            }
        }.getOrNull()
    }

    private fun readPartText(partId: Long): String? = runCatching {
        val uri = Uri.withAppendedPath(Telephony.Mms.Part.CONTENT_URI, partId.toString())
        context.contentResolver.openInputStream(uri)?.use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        }
    }.getOrNull()

    companion object {
        /** 복사할 이미지 MIME 형식. */
        val IMAGE_MIME_TYPES = listOf("image/jpeg", "image/png", "image/gif", "image/webp", "image/jpg")

        /** sourceId 문자열(명세서 6장). */
        const val SOURCE_ID = "mms"
    }
}