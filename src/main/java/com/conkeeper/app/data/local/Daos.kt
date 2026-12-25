package com.conkeeper.app.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** 보관함 요약. usable=사용 가능 수, expiringSoon=30일 안에 만료될 수. */
data class VaultSummary(val usable: Int, val expiringSoon: Int)

/** 설정 화면의 소스별 등록 수. */
data class SourceCount(val sourceType: String, val count: Int)

@Dao
interface GiftIconDao {

    /**
     * 보관함 목록. statusFilter가 -1이면 전체. 확인함에서 아직 등록하지 않은 후보는 넣지 않는다.
     * 만료 임박순: 사용 가능 항목은 유효기간 오름차순, 나머지는 등록 시각 내림차순.
     */
    @Query(
        """
        SELECT * FROM gifticon
        WHERE needsReview = 0
          AND (:statusFilter = -1 OR status = :statusFilter)
          AND (:query = '' OR brand LIKE '%' || :query || '%'
               OR productName LIKE '%' || :query || '%'
               OR barcodeValue LIKE '%' || :query || '%')
        ORDER BY
          CASE WHEN status = 0 AND expiresOn IS NOT NULL THEN expiresOn ELSE 86400000000000 END ASC,
          registeredAt DESC
        """
    )
    fun observeList(statusFilter: Int, query: String): Flow<List<GiftIcon>>

    @Query("SELECT * FROM gifticon WHERE id = :id")
    fun observeById(id: Long): Flow<GiftIcon?>

    @Query("SELECT * FROM gifticon WHERE id = :id")
    suspend fun getById(id: Long): GiftIcon?

    @Query(
        """
        SELECT COUNT(*) AS usable,
               SUM(CASE WHEN expiresOn IS NOT NULL AND expiresOn >= :today AND expiresOn <= :threshold THEN 1 ELSE 0 END) AS expiringSoon
        FROM gifticon WHERE status = 0 AND needsReview = 0
        """
    )
    fun observeSummary(today: Long, threshold: Long): Flow<VaultSummary>

    /** 확인함: 판정 후보와 인식 실패 항목. 최신순. */
    @Query("SELECT * FROM gifticon WHERE needsReview = 1 ORDER BY registeredAt DESC")
    fun observeReviewItems(): Flow<List<GiftIcon>>

    @Query("SELECT COUNT(*) FROM gifticon WHERE needsReview = 1")
    fun observeReviewCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM gifticon WHERE needsReview = 1")
    suspend fun reviewCount(): Int

    @Query("SELECT * FROM gifticon WHERE barcodeValue = :barcodeValue LIMIT 1")
    suspend fun findByBarcode(barcodeValue: String): GiftIcon?

    @Query("SELECT COUNT(*) FROM gifticon")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM gifticon WHERE sourceType = :sourceType")
    suspend fun countBySource(sourceType: String): Int

    /** 설정 화면: 소스별 등록 수. */
    @Query("SELECT sourceType AS sourceType, COUNT(*) AS count FROM gifticon GROUP BY sourceType")
    fun observeSourceCounts(): Flow<List<SourceCount>>

    /** 만료 점검 작업용: 사용 가능 항목 전체. */
    @Query("SELECT * FROM gifticon WHERE status = 0")
    suspend fun getAvailable(): List<GiftIcon>

    /** 오늘 만료 알림 대상: 사용 가능 + 유효기간이 오늘 inclusive 이후 30일 내. */
    @Query("SELECT * FROM gifticon WHERE status = 0 AND expiresOn IS NOT NULL")
    suspend fun getWithExpiry(): List<GiftIcon>

    @Query("SELECT * FROM gifticon WHERE status = 0 AND expiresOn IS NOT NULL AND expiresOn <= :threshold")
    suspend fun getExpiringBefore(threshold: Long): List<GiftIcon>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(giftIcon: GiftIcon): Long

    @Update
    suspend fun update(giftIcon: GiftIcon)

    @Delete
    suspend fun delete(giftIcon: GiftIcon)

    @Query("UPDATE gifticon SET status = :status, usedAt = :usedAt WHERE id = :id")
    suspend fun setStatus(id: Long, status: Int, usedAt: Long?)

    @Query("UPDATE gifticon SET needsReview = :needsReview WHERE id = :id")
    suspend fun setNeedsReview(id: Long, needsReview: Boolean)
}

@Dao
interface ProcessedItemDao {

    @Query("SELECT * FROM processed_item WHERE sourceId = :sourceId AND sourceKey = :sourceKey")
    suspend fun find(sourceId: String, sourceKey: String): ProcessedItem?

    @Query("SELECT COUNT(*) FROM processed_item WHERE sourceId = :sourceId")
    suspend fun countBySource(sourceId: String): Int

    @Query("SELECT * FROM processed_item WHERE contentHash = :hash LIMIT 1")
    suspend fun findByContentHash(hash: String): ProcessedItem?

    @Query("SELECT * FROM processed_item WHERE dhash = :dhash LIMIT 1")
    suspend fun findByDhash(dhash: Long): ProcessedItem?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ProcessedItem)

    /** 사용자가 지운 그림 표시. 자동 스캔은 계속 막고, 공유하기로는 다시 등록할 수 있게 한다. */
    @Query("UPDATE processed_item SET result = 'deleted' WHERE contentHash = :hash AND result IN ('registered', 'candidate')")
    suspend fun markDeleted(hash: String)

    @Query("SELECT retryCount FROM processed_item WHERE sourceId = :sourceId AND sourceKey = :sourceKey")
    suspend fun getRetryCount(sourceId: String, sourceKey: String): Int
}

@Dao
interface SyncCheckpointDao {

    @Query("SELECT * FROM sync_checkpoint WHERE sourceId = :sourceId")
    suspend fun get(sourceId: String): SyncCheckpoint?

    @Query("SELECT * FROM sync_checkpoint ORDER BY sourceId")
    fun observeAll(): Flow<List<SyncCheckpoint>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(checkpoint: SyncCheckpoint)

    @Query("DELETE FROM sync_checkpoint")
    suspend fun deleteAll()
}

@Dao
interface WatchFolderDao {

    @Query("SELECT * FROM watch_folder ORDER BY addedAt")
    fun observeAll(): Flow<List<WatchFolder>>

    @Query("SELECT * FROM watch_folder WHERE enabled = 1 ORDER BY addedAt")
    suspend fun getEnabled(): List<WatchFolder>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: WatchFolder)

    @Query("UPDATE watch_folder SET enabled = :enabled WHERE relativePath = :relativePath")
    suspend fun setEnabled(relativePath: String, enabled: Boolean)

    @Query("DELETE FROM watch_folder WHERE relativePath = :relativePath")
    suspend fun delete(relativePath: String)
}

@Dao
interface SendRecordDao {

    /** 한 기프티콘의 보낸 기록. 최신순. */
    @Query("SELECT * FROM send_record WHERE giftIconId = :giftIconId ORDER BY sentAt DESC")
    fun observeByGiftIcon(giftIconId: Long): Flow<List<SendRecord>>

    @Insert
    suspend fun insert(record: SendRecord): Long

    @Query("DELETE FROM send_record WHERE giftIconId = :giftIconId")
    suspend fun deleteByGiftIcon(giftIconId: Long)
}
