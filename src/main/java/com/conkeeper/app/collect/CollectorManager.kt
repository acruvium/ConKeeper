package com.conkeeper.app.collect

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.conkeeper.app.analyze.AnalysisResult
import com.conkeeper.app.analyze.DetectionConfig
import com.conkeeper.app.analyze.GiftIconAnalyzer
import com.conkeeper.app.data.local.AppDatabase
import com.conkeeper.app.data.local.GiftIcon
import com.conkeeper.app.data.local.ProcessedItem
import com.conkeeper.app.data.local.SyncCheckpoint
import com.conkeeper.app.data.prefs.SettingsStore
import com.conkeeper.app.data.repo.GiftIconRepository
import com.conkeeper.app.data.repo.RegisterOutcome
import com.conkeeper.app.data.repo.RegisterResult
import com.conkeeper.app.notify.Notifier
import com.conkeeper.app.util.DateUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 한 번의 동기화 결과 요약. */
data class SyncReport(
    val registered: Int = 0,
    val merged: Int = 0,
    val duplicates: Int = 0,
    val candidates: Int = 0,
    val rejected: Int = 0,
    val failed: Int = 0,
    /** 시간 예산이 다 돼 훑지 못한 항목이 남았으면 true. 곧바로 이어서 실행해야 한다. */
    val hasMore: Boolean = false,
    /** 다시 시도할 실패 항목 때문에 멈춘 소스가 있으면 true. 잠시 뒤 이어서 실행해야 한다. */
    val retryPending: Boolean = false,
) {
    val total: Int get() = registered + merged + duplicates + candidates + rejected + failed
    operator fun plus(other: SyncReport) = SyncReport(
        registered + other.registered,
        merged + other.merged,
        duplicates + other.duplicates,
        candidates + other.candidates,
        rejected + other.rejected,
        failed + other.failed,
        hasMore || other.hasMore,
        retryPending || other.retryPending,
    )
}

/** 소스 하나를 동기화한 결과. */
class SourceSyncResult {
    var registered = 0
    var merged = 0
    var duplicates = 0
    var candidates = 0
    var rejected = 0
    var failed = 0
    var hasMore = false
    var retryPending = false
    val registeredItems = mutableListOf<GiftIcon>()
}

/**
 * 수집 오케스트레이터.
 * 소스별로 체크포인트 이후 항목만 한 번에 최대 [BATCH_SIZE]건씩 처리하고,
 * 묶음이 성공한 뒤에야 체크포인트를 앞으로 옮긴다.
 * 체크포인트가 없는 첫 실행은 전체 기간을, 이후에는 마지막으로 확인한 지점부터 훑는다.
 * 한 번의 실행은 [RUN_TIME_BUDGET_MS] 안에서 끝내고, 남은 항목은 [SyncReport.hasMore]로 알린다.
 */
class CollectorManager(
    private val context: Context,
    private val db: AppDatabase,
    private val imageStore: ImageStore,
    private val settings: SettingsStore,
    private val notifier: Notifier,
) {
    private val giftRepo = GiftIconRepository(context, db, imageStore)
    private val processedDao = db.processedItemDao()
    private val checkpointDao = db.syncCheckpointDao()
    private val watchFolderDao = db.watchFolderDao()
    private val mmsCollector = MmsCollector(context)
    private val mediaCollector = MediaStoreCollector(context)

    /** 주기·지금·첫 동기화 작업이 겹쳐 같은 항목을 두 번 처리하지 않도록 한 번에 하나만 돈다. */
    private val syncMutex = Mutex()

    suspend fun syncAll(): SyncReport {
        // WorkManager 작업은 10분을 넘기면 중단되므로 그 전에 새 묶음 시작을 멈춘다.
        // 앞선 동기화를 기다리는 시간도 작업 시간에 들어가므로 잠금 전에 잰다.
        val deadline = DateUtils.nowMillis() + RUN_TIME_BUDGET_MS
        return syncMutex.withLock { syncAllLocked(deadline) }
    }

    private suspend fun syncAllLocked(deadline: Long): SyncReport {
        val config = DetectionConfig.load(context)
        val analyzer = GiftIconAnalyzer(context, config)
        val current = settings.settingsFlow.first()
        val now = DateUtils.nowMillis()

        var report = SyncReport()
        val newlyRegistered = mutableListOf<GiftIcon>()
        var newCandidates = 0

        // 1) 문자(MMS)
        if (current.mmsEnabled && hasPermission(Manifest.permission.READ_SMS)) {
            val r = syncMmsSource(analyzer, deadline)
            report += r.toReport()
            newlyRegistered += r.registeredItems
            newCandidates += r.candidates
        }

        // 2) 카카오톡 사진함
        if (current.kakaoEnabled && hasPermission(Manifest.permission.READ_MEDIA_IMAGES)) {
            val r = syncMediaSource(
                analyzer,
                MediaStoreCollector.KAKAO_SOURCE_ID,
                MediaStoreCollector.KAKAO_FOLDER,
                deadline,
            )
            report += r.toReport()
            newlyRegistered += r.registeredItems
            newCandidates += r.candidates
        }

        // 3) 감시 폴더(갤러리 기타)
        if (hasPermission(Manifest.permission.READ_MEDIA_IMAGES)) {
            for (folder in watchFolderDao.getEnabled()) {
                val r = syncMediaSource(
                    analyzer,
                    MediaStoreCollector.sourceIdOf(folder.relativePath),
                    folder.relativePath,
                    deadline,
                )
                report += r.toReport()
                newlyRegistered += r.registeredItems
                newCandidates += r.candidates
            }
        }

        settings.setLastSyncAt(now)

        // 4) 알림: 신규 등록은 묶음으로, 확인 필요는 개수만
        if (newlyRegistered.isNotEmpty()) {
            notifier.notifyNewRegistered(newlyRegistered)
        }
        if (newCandidates > 0) {
            notifier.notifyReview(giftRepo.observeReviewCount().first())
        }
        return report
    }

    private suspend fun syncMmsSource(analyzer: GiftIconAnalyzer, deadline: Long): SourceSyncResult {
        val result = SourceSyncResult()
        val sourceId = MmsCollector.SOURCE_ID
        val checkpoint = checkpointDao.get(sourceId)

        // 체크포인트가 없으면(첫 실행) 가장 오래된 문자부터 전체를 훑는다.
        var lastDate = checkpoint?.lastTimestamp ?: 0L
        var lastId = checkpoint?.lastRowId ?: 0L
        var imported = checkpoint?.importedCount ?: 0

        while (true) {
            if (DateUtils.nowMillis() >= deadline) {
                result.hasMore = true
                break
            }
            val batch = mmsCollector.fetchAfter(lastDate, lastId, BATCH_SIZE)
            val scannedUpTo = batch.lastScanned ?: break

            // 다시 시도할 실패 항목이 생기면 그 앞까지만 체크포인트를 옮긴다.
            var pendingRetry = false
            var lastDone: MmsImageCandidate? = null
            val registeredBefore = result.registered

            for (candidate in batch.candidates) {
                val done = processItem(
                    analyzer = analyzer,
                    sourceId = sourceId,
                    key = "${candidate.messageId}:${candidate.partId}",
                    idHint = "mms${candidate.messageId}",
                    sourceType = "mms",
                    sourceRef = "메시지 ${candidate.messageId}",
                    receivedAt = candidate.date,
                    mmsBody = candidate.body,
                    readBytes = { mmsCollector.readPartBytes(candidate.partId) },
                    findSender = { mmsCollector.findSender(candidate.messageId) },
                    result = result,
                )
                if (!done) pendingRetry = true
                if (!pendingRetry) lastDone = candidate
            }
            imported += result.registered - registeredBefore

            if (pendingRetry) {
                lastDone?.let {
                    lastDate = it.date
                    lastId = it.messageId
                }
            } else {
                // 이미지가 없는 메시지까지 훑은 위치로 옮긴다.
                lastDate = scannedUpTo.first
                lastId = scannedUpTo.second
            }
            checkpointDao.upsert(
                SyncCheckpoint(
                    sourceId = sourceId,
                    lastTimestamp = lastDate,
                    lastRowId = lastId,
                    lastGeneration = 0,
                    lastRunAt = DateUtils.nowMillis(),
                    lastResult = "success",
                    importedCount = imported,
                )
            )
            if (pendingRetry) {
                result.retryPending = true
                break
            }
            if (!batch.hasMore) break
        }
        return result
    }

    private suspend fun syncMediaSource(
        analyzer: GiftIconAnalyzer,
        sourceId: String,
        folderPath: String,
        deadline: Long,
    ): SourceSyncResult {
        val result = SourceSyncResult()
        val checkpoint = checkpointDao.get(sourceId)
        // 체크포인트가 없으면(첫 실행) 폴더 전체를 훑는다.
        var lastGeneration = checkpoint?.lastGeneration ?: 0L
        var lastRowId = checkpoint?.lastRowId ?: 0L
        var imported = checkpoint?.importedCount ?: 0

        while (true) {
            if (DateUtils.nowMillis() >= deadline) {
                result.hasMore = true
                break
            }
            val candidates = mediaCollector.fetchAfter(folderPath, lastGeneration, lastRowId, BATCH_SIZE)
            if (candidates.isEmpty()) break

            var pendingRetry = false
            var lastDone: MediaImageCandidate? = null
            val registeredBefore = result.registered

            for (candidate in candidates) {
                val done = processItem(
                    analyzer = analyzer,
                    sourceId = sourceId,
                    key = candidate.mediaId.toString(),
                    idHint = "media${candidate.mediaId}",
                    sourceType = sourceId,
                    sourceRef = folderPath,
                    receivedAt = candidate.dateAdded,
                    mmsBody = null,
                    readBytes = { mediaCollector.readBytes(candidate) },
                    findSender = { null },
                    result = result,
                )
                if (!done) pendingRetry = true
                if (!pendingRetry) lastDone = candidate
            }
            imported += result.registered - registeredBefore

            // 세대 번호가 지원되면 세대+ID, 아니면 추가 시각(_ID) 기준 체크포인트를 남긴다.
            lastDone?.let {
                lastGeneration = it.generation
                lastRowId = it.mediaId
            }
            checkpointDao.upsert(
                SyncCheckpoint(
                    sourceId = sourceId,
                    lastTimestamp = lastDone?.dateAdded ?: checkpoint?.lastTimestamp ?: 0L,
                    lastRowId = lastRowId,
                    lastGeneration = lastGeneration,
                    lastRunAt = DateUtils.nowMillis(),
                    lastResult = "success",
                    importedCount = imported,
                )
            )
            if (pendingRetry) {
                result.retryPending = true
                break
            }
            if (candidates.size < BATCH_SIZE) break
        }
        return result
    }

    /**
     * 원본 항목 하나를 읽고 → 저장하고 → 판별해서 등록/확인함/제외로 나눈다.
     * @return 처리가 끝났으면 true, 실패해서 다음 실행에서 다시 시도해야 하면 false
     */
    private suspend fun processItem(
        analyzer: GiftIconAnalyzer,
        sourceId: String,
        key: String,
        idHint: String,
        sourceType: String,
        sourceRef: String,
        receivedAt: Long,
        mmsBody: String?,
        readBytes: suspend () -> ByteArray?,
        findSender: suspend () -> String?,
        result: SourceSyncResult,
    ): Boolean {
        // 이미 끝난 항목은 건너뛴다. 실패 기록은 재시도 한도 전까지 다시 시도한다.
        val previous = processedDao.find(sourceId, key)
        if (previous != null && (previous.result != "failed" || previous.retryCount >= RETRY_LIMIT)) {
            return true
        }

        val bytes = readBytes()
        if (bytes == null || bytes.isEmpty()) {
            return !recordFailure(sourceId, key, null, sourceType, sourceRef, receivedAt, result)
        }

        val stored = imageStore.storeBytes(bytes, idHint)
        val analysis = try {
            analyzer.analyze(stored.imagePath, mmsBody, findSender())
        } catch (e: Exception) {
            return !recordFailure(sourceId, key, stored, sourceType, sourceRef, receivedAt, result)
        }

        when (analysis.decision) {
            AnalysisResult.Decision.AUTO -> {
                val outcome = giftRepo.register(analysis, stored, sourceType, sourceRef, receivedAt)
                when (outcome.result) {
                    RegisterResult.REGISTERED -> {
                        result.registered++
                        outcome.id?.let { db.giftIconDao().getById(it) }?.let { result.registeredItems += it }
                    }
                    RegisterResult.MERGED -> result.merged++
                    RegisterResult.DUPLICATE -> result.duplicates++
                }
                giftRepo.recordProcessed(sourceId, key, stored.contentHash, stored.dhash, "registered", analysis.score)
            }
            AnalysisResult.Decision.REVIEW -> {
                giftRepo.register(analysis, stored, sourceType, sourceRef, receivedAt)
                result.candidates++
                giftRepo.recordProcessed(sourceId, key, stored.contentHash, stored.dhash, "candidate", analysis.score)
            }
            AnalysisResult.Decision.REJECT -> {
                // 기프티콘이 아니라고 판정한 항목도 "처리됨"으로 기록해 다시 검사하지 않는다.
                imageStore.deleteImages(stored.imagePath, stored.thumbPath)
                result.rejected++
                giftRepo.recordProcessed(sourceId, key, stored.contentHash, stored.dhash, "rejected", analysis.score)
            }
        }
        return true
    }

    /**
     * 읽기·인식 실패 기록. 실패 횟수를 누적하고, [RETRY_LIMIT]번째 실패이면
     * 확인함 탭에 "수동 확인" 후보로 올린다(명세서: 3회 실패 시 수동 확인).
     * @return 다음 실행에서 다시 시도해야 하면 true
     */
    private suspend fun recordFailure(
        sourceId: String,
        key: String,
        stored: StoredImage?,
        sourceType: String,
        sourceRef: String,
        receivedAt: Long,
        result: SourceSyncResult,
    ): Boolean {
        val retries = processedDao.getRetryCount(sourceId, key) + 1
        val giveUp = retries >= RETRY_LIMIT
        val demote = giveUp && stored != null

        if (giveUp && stored != null) {
            // 확인함 등록을 처리 기록보다 먼저 한다. 기록을 먼저 남기면 register가 같은 내용 해시의
            // 그 기록을 보고 중복으로 판단해 이미지를 지워 버려, 확인함에 아무것도 올라가지 않는다.
            val fallback = AnalysisResult(
                score = 0,
                decision = AnalysisResult.Decision.REVIEW,
                barcode = null,
                ocrText = "",
                expiryEpochDay = null,
                brand = null,
                productName = "인식 실패 — 수동 확인 필요",
                amount = null,
                reasons = emptyList(),
            )
            giftRepo.register(fallback, stored, sourceType, sourceRef, receivedAt)
            result.candidates++
        } else if (stored != null) {
            // 다음 실행에서 다시 저장하므로 이번 복사본은 지운다.
            imageStore.deleteImages(stored.imagePath, stored.thumbPath)
        }

        processedDao.upsert(
            ProcessedItem(
                sourceId = sourceId,
                sourceKey = key,
                contentHash = stored?.contentHash,
                dhash = stored?.dhash ?: 0L,
                result = if (demote) "candidate" else "failed",
                score = 0,
                retryCount = retries,
                processedAt = DateUtils.nowMillis(),
            )
        )
        result.failed++
        return !giveUp
    }

    private fun SourceSyncResult.toReport() =
        SyncReport(registered, merged, duplicates, candidates, rejected, failed, hasMore, retryPending)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        /** 한 번의 묶음 크기(명세서: 최대 50건). */
        const val BATCH_SIZE = 50

        /**
         * 한 번의 실행에서 새 묶음을 시작할 수 있는 시간(6분).
         * WorkManager의 10분 제한 안에서 마지막 묶음까지 끝낼 여유를 둔다.
         */
        const val RUN_TIME_BUDGET_MS = 6 * 60 * 1000L

        /** 이 횟수 이상 실패하면 확인함으로 올린다. */
        const val RETRY_LIMIT = 3
    }
}
