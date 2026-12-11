package com.conkeeper.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 기프티콘 한 건. 명세서 6장의 gifticon 테이블. */
@Entity(tableName = "gifticon")
data class GiftIcon(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val brand: String,
    val productName: String,
    val barcodeValue: String?,
    val barcodeFormat: String?,
    /** 유효기간. epoch day(1970-01-01로부터 지난 날). 없으면 null. */
    val expiresOn: Long?,
    /** 금액형 상품권의 금액(원). 없으면 null. */
    val amount: Long?,
    /** 0=사용 가능, 1=사용 완료, 2=만료 */
    val status: Int,
    val imagePath: String?,
    val thumbPath: String?,
    /** mms | kakao | media:DCIM/Screenshots | share | manual */
    val sourceType: String,
    val sourceRef: String?,
    /** 받은 시각(ms). MMS 수신 시각 또는 파일 추가 시각. */
    val receivedAt: Long?,
    val registeredAt: Long,
    val usedAt: Long?,
    val memo: String,
    /** 확인함에 올라간 후보이면 true. */
    val needsReview: Boolean,
    /** 손으로 고친 필드 목록(쉼표 구분). 재스캔이 덮어쓰지 않는다. */
    val editedFields: String,
    val score: Int,
) {
    companion object {
        const val STATUS_AVAILABLE = 0
        const val STATUS_USED = 1
        const val STATUS_EXPIRED = 2
    }
}

/** 처리한 원본 항목 기록. 재검사와 중복 방지용. 명세서 6장의 processed_item 테이블. */
@Entity(tableName = "processed_item", primaryKeys = ["sourceId", "sourceKey"])
data class ProcessedItem(
    /** mms | kakao | media:DCIM/Screenshots 등 */
    val sourceId: String,
    /** MMS는 "메시지ID:파트ID", 갤러리는 MediaStore _ID */
    val sourceKey: String,
    val contentHash: String?,
    val dhash: Long?,
    /** registered | candidate | rejected | failed */
    val result: String,
    val score: Int,
    val retryCount: Int,
    val processedAt: Long,
)

/** 소스별 마지막 가져온 위치. 명세서 6장의 sync_checkpoint 테이블. */
@Entity(tableName = "sync_checkpoint")
data class SyncCheckpoint(
    @PrimaryKey val sourceId: String,
    /** MMS: 마지막 처리 메시지의 수신 시각, MediaStore: 마지막 파일의 DATE_ADDED */
    val lastTimestamp: Long,
    /** MMS: 마지막 처리 메시지 _id, MediaStore: 마지막 파일 _ID */
    val lastRowId: Long,
    /** MediaStore 세대 번호(GENERATION_ADDED). 1순위 기준. */
    val lastGeneration: Long,
    val lastRunAt: Long,
    /** success | failed | skipped */
    val lastResult: String,
    val importedCount: Int,
)

/** 감시하는 갤러리 폴더. 명세서 6장의 watch_folder 테이블. */
@Entity(tableName = "watch_folder")
data class WatchFolder(
    /** MediaStore relative_path 기준 폴더 경로. 예: DCIM/Screenshots */
    @PrimaryKey val relativePath: String,
    val label: String,
    val enabled: Boolean,
    val addedAt: Long,
)