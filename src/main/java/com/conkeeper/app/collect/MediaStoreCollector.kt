package com.conkeeper.app.collect

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** MediaStore에서 가져온 이미지 한 건. */
data class MediaImageCandidate(
    val mediaId: Long,
    /** 파일 추가 시각(ms). */
    val dateAdded: Long,
    /** MediaStore 세대 번호. 지원되지 않으면 0. */
    val generation: Long,
    val relativePath: String,
    val sizeBytes: Long,
    val uri: Uri,
)

/**
 * 갤러리 증분 수집기.
 * 카카오톡 사진함(Pictures/KakaoTalk/)과 감시 폴더를 스캔한다.
 * 체크포인트: GENERATION_ADDED 1순위, 같으면 MediaStore _ID.
 * 파일 날짜 대신 세대 번호를 쓰는 이유: 과거 날짜로 찍힌 이미지가 나중에 들어와도 놓치지 않기 위해.
 */
class MediaStoreCollector(private val context: Context) {

    /**
     * 폴더 기준 체크포인트 이후 이미지 후보를 가져온다.
     * @param folderPrefix MediaStore relative_path 접두사. 예: "Pictures/KakaoTalk/"
     * @param lastGeneration 마지막 처리 세대 번호
     * @param lastRowId 마지막 처리 MediaStore _ID
     */
    suspend fun fetchAfter(
        folderPrefix: String,
        lastGeneration: Long,
        lastRowId: Long,
        limit: Int = 50,
    ): List<MediaImageCandidate> = withContext(Dispatchers.IO) {
        val projection = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.SIZE,
        )
        // 세대 번호 컬럼은 공개 API가 아니므로 문자열로 시도한다. 실패하면 0으로 둔다.
        var generationColumnIndex = -1
        val generationColumn = "generation_added"
        try {
            val testCursor = context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID, generationColumn),
                null, null, null,
            )
            testCursor?.use {
                generationColumnIndex = it.getColumnIndex(generationColumn)
            }
        } catch (e: Exception) {
            generationColumnIndex = -1
        }
        if (generationColumnIndex >= 0) projection.add(generationColumn)

        val prefix = if (folderPrefix.endsWith("/")) folderPrefix else "$folderPrefix/"
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("$prefix%")

        // 세대 번호 정렬 1순위, 없으면 추가 시각 + _ID
        val sortOrder = if (generationColumnIndex >= 0) {
            "$generationColumn ASC, ${MediaStore.MediaColumns._ID} ASC"
        } else {
            "${MediaStore.MediaColumns.DATE_ADDED} ASC, ${MediaStore.MediaColumns._ID} ASC"
        }

        val result = mutableListOf<MediaImageCandidate>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection.toTypedArray(),
                selection,
                args,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val relCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                // 메인 커서에서는 컬럼 위치를 직접 찾는다(테스트 커서와 순서가 다를 수 있음).
                val genCol = if (generationColumnIndex >= 0) {
                    cursor.getColumnIndex(generationColumn)
                } else {
                    -1
                }

                while (cursor.moveToNext() && result.size < limit) {
                    val id = cursor.getLong(idCol)
                    val generation = if (genCol >= 0) cursor.getLong(genCol) else 0L
                    // 체크포인트 이후 항목만 골라낸다(세대 번호 1순위, 같으면 _ID).
                    val isNew = generation > lastGeneration ||
                        (generation == lastGeneration && id > lastRowId)
                    if (!isNew) continue
                    val dateAdded = cursor.getLong(dateCol) * 1000L
                    result.add(
                        MediaImageCandidate(
                            mediaId = id,
                            dateAdded = dateAdded,
                            generation = generation,
                            relativePath = cursor.getString(relCol) ?: prefix,
                            sizeBytes = cursor.getLong(sizeCol),
                            uri = Uri.withAppendedPath(
                                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                                id.toString(),
                            ),
                        )
                    )
                }
            }
        }
        result
    }

    /**
     * 사진이 들어 있는 폴더별 사진 수. 감시 폴더를 트리에서 고를 때 쓴다.
     * 키는 끝 슬래시를 뺀 relative_path(예: "Pictures/KakaoTalk").
     */
    suspend fun listImageFolders(): Map<String, Int> = withContext(Dispatchers.IO) {
        val counts = mutableMapOf<String, Int>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
                null, null, null,
            )?.use { cursor ->
                val relCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                while (cursor.moveToNext()) {
                    val path = cursor.getString(relCol)?.trim('/') ?: continue
                    if (path.isEmpty()) continue
                    counts[path] = (counts[path] ?: 0) + 1
                }
            }
        }
        counts
    }

    /** 이미지 바이트 읽기. 실패하면 null. */
    suspend fun readBytes(candidate: MediaImageCandidate): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(candidate.uri)?.use { it.readBytes() }
        }.getOrNull()
    }

    companion object {
        /** 카카오톡 사진함 폴더. sourceId는 "media:Pictures/KakaoTalk/" 형태. */
        const val KAKAO_FOLDER = "Pictures/KakaoTalk"
        const val KAKAO_SOURCE_ID = "media:$KAKAO_FOLDER/"

        fun sourceIdOf(folderPath: String): String = "media:$folderPath"
    }
}