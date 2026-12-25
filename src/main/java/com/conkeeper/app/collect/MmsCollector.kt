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
    /** 수신 시각(ms). MMS 저장소의 date 컬럼은 초 단위라 1000을 곱해 둔다. */
    val date: Long,
    val threadId: Long,
    val body: String?,
    val mimeType: String,
)

/**
 * 한 번의 조회 결과.
 * @param lastScanned 이번에 훑은 마지막 메시지의 (수신 시각 ms, _id). 이미지가 없는 메시지도 포함하므로
 *   체크포인트를 여기까지 옮기면 장문 문자(LMS)만 이어져도 수집이 멈추지 않는다. 훑은 메시지가 없으면 null.
 * @param hasMore 훑지 못한 메시지가 더 남아 있을 수 있으면 true
 */
data class MmsFetchResult(
    val candidates: List<MmsImageCandidate>,
    val lastScanned: Pair<Long, Long>?,
    val hasMore: Boolean,
)

/**
 * 문자(MMS) 증분 수집기.
 * content://mms 와 content://mms/part 에서 이미지 파트(JPEG, PNG, GIF)만 읽는다.
 * 체크포인트: 마지막으로 처리한 메시지의 수신 시각(date)과 _id.
 */
class MmsCollector(private val context: Context) {

    /**
     * 체크포인트 이후의 이미지 파트 후보를 최대 [limit]건 가져온다.
     * 오래된 순서로 훑으며, 결과의 [MmsFetchResult.lastScanned]가 새 체크포인트가 된다.
     * @param lastDate 체크포인트 수신 시각(ms)
     */
    suspend fun fetchAfter(lastDate: Long, lastId: Long, limit: Int): MmsFetchResult =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val maxMessages = limit * 10
            // MMS date 컬럼은 초 단위
            val lastDateSec = lastDate / 1000L

            // 1) 체크포인트 이후 메시지 목록(오래된 순)
            val messages = mutableListOf<Triple<Long, Long, Long>>() // messageId, date, threadId
            val messageProjection = arrayOf(
                Telephony.Mms._ID,
                Telephony.Mms.DATE,
                Telephony.Mms.THREAD_ID,
            )
            // 받은 문자만 본다. 보낸 문자까지 훑으면 콘지기에서 남에게 보낸 쿠폰이 새 쿠폰으로 다시 등록된다.
            val selection = "${Telephony.Mms.MESSAGE_BOX} = ? AND " +
                "(${Telephony.Mms.DATE} > ? OR (${Telephony.Mms.DATE} = ? AND ${Telephony.Mms._ID} > ?))"
            val args = arrayOf(
                Telephony.Mms.MESSAGE_BOX_INBOX.toString(),
                lastDateSec.toString(),
                lastDateSec.toString(),
                lastId.toString(),
            )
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
                    while (cursor.moveToNext() && messages.size < maxMessages) {
                        messages.add(Triple(cursor.getLong(idCol), cursor.getLong(dateCol) * 1000L, cursor.getLong(threadCol)))
                    }
                }
            }

            val result = mutableListOf<MmsImageCandidate>()
            var lastScanned: Pair<Long, Long>? = null
            var stoppedEarly = false
            for ((messageId, date, threadId) in messages) {
                if (result.size >= limit) {
                    stoppedEarly = true
                    break
                }
                lastScanned = date to messageId

                // 2) 메시지 파트에서 본문과 이미지 파트 찾기
                var body: String? = null
                var imagePartId = -1L
                var imageMime = ""
                val partProjection = arrayOf(
                    Telephony.Mms.Part._ID,
                    Telephony.Mms.Part.CONTENT_TYPE,
                    Telephony.Mms.Part.NAME,
                    Telephony.Mms.Part.TEXT,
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
                        val textCol = cursor.getColumnIndexOrThrow(Telephony.Mms.Part.TEXT)
                        while (cursor.moveToNext()) {
                            val ct = cursor.getString(ctCol) ?: continue
                            if (ct.startsWith("text/plain") && body == null) {
                                // 본문은 대개 text 컬럼에 들어 있고 파일(_data)이 없다. 없을 때만 파일로 읽는다.
                                body = cursor.getString(textCol) ?: readPartText(cursor.getLong(idCol))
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
            MmsFetchResult(result, lastScanned, hasMore = stoppedEarly || messages.size >= maxMessages)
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
     * 주소 목록에는 받는 사람도 섞여 있으므로 보낸 사람(type=137) 행을 고른다.
     * 발신번호 점수는 등록 번호 목록이 있을 때만 효력이 있다.
     */
    suspend fun findSender(messageId: Long): String? = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse("content://mms/$messageId/addr")
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val addrCol = cursor.getColumnIndex("address")
                    .takeIf { it >= 0 }
                    ?: return@use null
                val typeCol = cursor.getColumnIndex("type")
                while (cursor.moveToNext()) {
                    if (typeCol < 0 || cursor.getInt(typeCol) == ADDR_TYPE_FROM) {
                        return@use cursor.getString(addrCol)
                    }
                }
                null
            }
        }.getOrNull()
    }

    /**
     * since(ms) 이후에 보낸(보낸편지함·발신 대기) 문자 중 가장 최근 것의 받는 사람 번호.
     * 기프티콘을 문자로 보내고 돌아왔을 때 받는 사람을 미리 채우는 데 쓴다. 못 찾으면 null.
     * (RCS 채팅으로 나간 경우 MMS 저장소에 남지 않아 찾지 못할 수 있다.)
     */
    suspend fun findSentRecipient(since: Long): String? = withContext(Dispatchers.IO) {
        runCatching {
            val messageId = context.contentResolver.query(
                Telephony.Mms.CONTENT_URI,
                arrayOf(Telephony.Mms._ID),
                "${Telephony.Mms.MESSAGE_BOX} IN (?, ?) AND ${Telephony.Mms.DATE} >= ?",
                arrayOf(
                    Telephony.Mms.MESSAGE_BOX_SENT.toString(),
                    Telephony.Mms.MESSAGE_BOX_OUTBOX.toString(),
                    // MMS 저장소의 date는 초 단위
                    (since / 1000).toString(),
                ),
                "${Telephony.Mms.DATE} DESC",
            )?.use { if (it.moveToFirst()) it.getLong(0) else null } ?: return@runCatching null

            val uri = Uri.parse("content://mms/$messageId/addr")
            context.contentResolver.query(uri, arrayOf("address", "type"), null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getInt(1) == ADDR_TYPE_TO) return@use cursor.getString(0)
                }
                null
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

        /** MMS 주소 행의 보낸 사람 유형(PduHeaders.FROM, 0x89). */
        private const val ADDR_TYPE_FROM = 137

        /** MMS 주소 행의 받는 사람 유형(PduHeaders.TO, 0x97). */
        private const val ADDR_TYPE_TO = 151
    }
}