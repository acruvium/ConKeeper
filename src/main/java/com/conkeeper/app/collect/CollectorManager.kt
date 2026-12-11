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

/** 한 번의 동기화 결과 요약. */
data class SyncReport(
    val registered: Int = 0,
    val merged: Int = 0,
    val duplicates: Int = 0,
    val candidates: Int = 0,
    val rejected: Int = 0,
    val failed: Int = 0,
) {
    val total: Int get() = registered + merged + duplicates + candidates + rejected + failed
    operator fun plus(other: SyncReport) = SyncReport(
        registered + other.registered,
        merged + other.merged,
        duplicates + other.duplicates,
        candidates + other.candidates,
        rejected + other.rejected,
        failed + other.failed,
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
    val registeredItems = mutableListOf<GiftIcon>()
}

/**
 * 수집 오케스트레이터.
 * 소스별로 체크포인트 이후 항목만 한 번에 최대 [BATCH_SIZE]건씩 처리하고,
 * 묶음이 성공한 뒤에야 체크포인트를 앞으로 옮긴다.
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

    suspend fun syncAll(): SyncReport {
        val config = DetectionConfig.load(context)
        val analyzer = GiftIconAnalyzer(context, config)
        val current = settings.settingsFlow.first()
        val now = DateUtils.nowMillis()

        // 첫 스캔 범위: 체크포인트가 없는 소스에만 적용된다.
        val initialSince = if (current.initialScanDays > 0) {
            now - current.initialScanDays * 24 * 60 * 60 * 1000L
        } else {
            Long.MIN_VALUE
        }

        var report = SyncReport()
        val newlyRegistered = mutableListOf<GiftIcon>()
        var newCandidates = 0

        // 1) 문자(MMS)
        if (current.mmsEnabled && hasPermission(Manifest.permission.READ_SMS)) {
            val r = syncMmsSource(analyzer, initialSince)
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
                initialSince,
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
                    Long.MIN_VALUE,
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

        // 첫 스캔 범위는 소진한다.
        if (current.initialScanDays > 0) {
            settings.setInitialScanDays(-1)
        }
        return report
    }

    private suspend fun syncMmsSource(analyzer: GiftIconAnalyzer, initialSince: Long): SourceSyncResult {
        val result = SourceSyncResult()
        val sourceId = MmsCollector.SOURCE_ID
        val checkpoint = checkpointDao.get(sourceId)

        // 첫 실행이면 과거 범위 제한을 적용
        val since = if (checkpoint == null && initialSince > Long.MIN_VALUE) initialSince else Long.MIN_VALUE

        var lastDate = checkpoint?.lastTimestamp ?: 0L
        var lastId = checkpoint?.lastRowId ?: 0L
        var imported = checkpoint?.importedCount ?: 0
        var batchCount = 0

        while (batchCount < MAX_BATCHES_PER_RUN) {
            val candidates = mmsCollector.fetchAfter(lastDate, lastId, BATCH_SIZE)
                .filter { it.date >= since }
            if (candidates.isEmpty()) break
            batchCount++

            var lastCandidate: MmsImageCandidate? = null

            for (candidate in candidates) {
                val key = "${candidate.messageId}:${candidate.partId}"
                if (processedDao.exists(sourceId, key) > 0) {
                    lastCandidate = candidate
                    continue
                }

                val bytes = mmsCollector.readPartBytes(candidate.partId)
                if (bytes == null || bytes.isEmpty()) {
                    recordFailure(sourceId, key, null, result)
                    lastCandidate = candidate
                    continue
                }

                val stored = imageStore.storeBytes(bytes, "mms${candidate.messageId}")
                val sender = mmsCollector.findSender(candidate.messageId)

                val analysis = try {
                    analyzer.analyze(stored.imagePath, candidate.body, sender)
                } catch (e: Exception) {
                    recordFailure(sourceId, key, stored, result)
                    lastCandidate = candidate
                    continue
                }

                when (analysis.decision) {
                    AnalysisResult.Decision.AUTO -> {
                        val outcome = giftRepo.register(
                            analysis = analysis,
                            stored = stored,
                            sourceType = "mms",
                            sourceRef = "메시지 ${candidate.messageId}",
                            receivedAt = candidate.date,
                        )
                        when (outcome.result) {
                            RegisterResult.REGISTERED -> {
                                result.registered++
                                imported++
                                outcome.id?.let { db.giftIconDao().getById(it) }?.let { result.registeredItems += it }
                            }
                            RegisterResult.MERGED -> result.merged++
                            RegisterResult.DUPLICATE -> result.duplicates++
                        }
                        giftRepo.recordProcessed(sourceId, key, stored.contentHash, stored.dhash, "registered", analysis.score)
                    }
                    AnalysisResult.Decision.REVIEW -> {
                        giftRepo.register(
                            analysis = analysis,
                            stored = stored,
                            sourceType = "mms",
                            sourceRef = "메시지 ${candidate.messageId}",
                            receivedAt = candidate.date,
                        )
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
                lastCandidate = candidate
            }

            // 묶음이 성공한 뒤에야 체크포인트를 앞으로 옮긴다.
            lastCandidate?.let {
                lastDate = it.date
                lastId = it.messageId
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
            if (candidates.size < BATCH_SIZE) break
        }
        return result
    }

    private suspend fun syncMediaSource(
        analyzer: GiftIconAnalyzer,
        sourceId: String,
        folderPath: String,
        initialSince: Long,
    ): SourceSyncResult {
        val result = SourceSyncResult()
        val checkpoint = checkpointDao.get(sourceId)
        var lastGeneration = checkpoint?.lastGeneration ?: 0L
        var lastRowId = checkpoint?.lastRowId ?: 0L
        var imported = checkpoint?.importedCount ?: 0
        val firstRun = checkpoint == null
        var batchCount = 0

        while (batchCount < MAX_BATCHES_PER_RUN) {
            val since = if (firstRun) initialSince else Long.MIN_VALUE
            val candidates = mediaCollector.fetchAfter(folderPath, lastGeneration, lastRowId, since, BATCH_SIZE)
            if (candidates.isEmpty()) break
            batchCount++

            var lastCandidate: MediaImageCandidate? = null

            for (candidate in candidates) {
                val key = candidate.mediaId.toString()
                if (processedDao.exists(sourceId, key) > 0) {
                    lastCandidate = candidate
                    continue
                }

                val bytes = mediaCollector.readBytes(candidate)
                if (bytes == null || bytes.isEmpty()) {
                    recordFailure(sourceId, key, null, result)
                    lastCandidate = candidate
                    continue
                }

                val stored = imageStore.storeBytes(bytes, "media${candidate.mediaId}")

                val analysis = try {
                    analyzer.analyze(stored.imagePath)
                } catch (e: Exception) {
                    recordFailure(sourceId, key, stored, result)
                    lastCandidate = candidate
                    continue
                }

                when (analysis.decision) {
                    AnalysisResult.Decision.AUTO -> {
                        val outcome = giftRepo.register(
                            analysis = analysis,
                            stored = stored,
                            sourceType = sourceId,
                            sourceRef = folderPath,
                            receivedAt = candidate.dateAdded,
                        )
                        when (outcome.result) {
                            RegisterResult.REGISTERED -> {
                                result.registered++
                                imported++
                                outcome.id?.let { db.giftIconDao().getById(it) }?.let { result.registeredItems += it }
                            }
                            RegisterResult.MERGED -> result.merged++
                            RegisterResult.DUPLICATE -> result.duplicates++
                        }
                        giftRepo.recordProcessed(sourceId, key, stored.contentHash, stored.dhash, "registered", analysis.score)
                    }
                    AnalysisResult.Decision.REVIEW -> {
                        giftRepo.register(
                            analysis = analysis,
                            stored = stored,
                            sourceType = sourceId,
                            sourceRef = folderPath,
                            receivedAt = candidate.dateAdded,
                        )
                        result.candidates++
                        giftRepo.recordProcessed(sourceId, key, stored.contentHash, stored.dhash, "candidate", analysis.score)
                    }
                    AnalysisResult.Decision.REJECT -> {
                        imageStore.deleteImages(stored.imagePath, stored.thumbPath)
                        result.rejected++
                        giftRepo.recordProcessed(sourceId, key, stored.contentHash, stored.dhash, "rejected", analysis.score)
                    }
                }
                lastCandidate = candidate
            }

            // 세대 번호가 지원되면 세대+ID, 아니면 추가 시각(_ID) 기준 체크포인트를 남긴다.
            lastCandidate?.let {
                lastGeneration = it.generation
                lastRowId = it.mediaId
            }
            checkpointDao.upsert(
                SyncCheckpoint(
                    sourceId = sourceId,
                    lastTimestamp = lastCandidate?.dateAdded ?: checkpoint?.lastTimestamp ?: 0L,
                    lastRowId = lastRowId,
                    lastGeneration = lastGeneration,
                    lastRunAt = DateUtils.nowMillis(),
                    lastResult = "success",
                    importedCount = imported,
                )
            )
            if (candidates.size < BATCH_SIZE) break
        }
        return result
    }

    /**
     * 읽기·인식 실패 기록. 실패 횟수를 누적하고, [RETRY_LIMIT]번이 넘으면
     * 확인함 탭에 "수동 확인" 후보로 올린다(명세서: 3회 실패 시 수동 확인).
     */
    private suspend fun recordFailure(
        sourceId: String,
        key: String,
        stored: StoredImage?,
        result: SourceSyncResult,
    ) {
        val retries = processedDao.getRetryCount(sourceId, key) + 1
        processedDao.upsert(
            ProcessedItem(
                sourceId = sourceId,
                sourceKey = key,
                contentHash = stored?.contentHash,
                dhash = stored?.dhash ?: 0L,
                result = "failed",
                score = 0,
                retryCount = retries,
                processedAt = DateUtils.nowMillis(),
            )
        )
        result.failed++

        if (stored != null && retries >= RETRY_LIMIT) {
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
            giftRepo.register(
                analysis = fallback,
                stored = stored,
                sourceType = if (sourceId.startsWith("media:")) sourceId else "mms",
                sourceRef = sourceId,
                receivedAt = DateUtils.nowMillis(),
            )
            result.candidates++
        }
    }

    private fun SourceSyncResult.toReport() =
        SyncReport(registered, merged, duplicates, candidates, rejected, failed)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        /** 한 번의 묶음 크기(명세서: 최대 50건). */
        const val BATCH_SIZE = 50

        /** 한 번의 실행에서 처리할 최대 묶음 수. */
        const val MAX_BATCHES_PER_RUN = 5

        /** 이 횟수 이상 실패하면 확인함으로 올린다. */
        const val RETRY_LIMIT = 3
    }
}
