package com.conkeeper.app.data.repo

import android.content.Context
import android.net.Uri
import com.conkeeper.app.analyze.AnalysisResult
import com.conkeeper.app.analyze.ExpiryParser
import com.conkeeper.app.analyze.GiftIconAnalyzer
import com.conkeeper.app.collect.ImageStore
import com.conkeeper.app.collect.StoredImage
import com.conkeeper.app.data.local.AppDatabase
import com.conkeeper.app.data.local.GiftIcon
import com.conkeeper.app.data.local.ProcessedItem
import com.conkeeper.app.data.local.SendRecord
import com.conkeeper.app.data.local.SourceCount
import com.conkeeper.app.data.local.VaultSummary
import com.conkeeper.app.util.DateUtils
import kotlinx.coroutines.flow.Flow
import java.io.File

/** 등록 결과. */
enum class RegisterResult { REGISTERED, MERGED, DUPLICATE }

/** 등록 호출 결과. REGISTERED면 새 항목 id, MERGED면 기존 항목 id. */
data class RegisterOutcome(val result: RegisterResult, val id: Long? = null)

/**
 * 기프티콘 데이터 저장소.
 * 중복 제거(바코드 → 내용 해시 → 지각 해시 순)와 등록·수정·삭제를 담당한다.
 */
class GiftIconRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val imageStore: ImageStore,
) {
    private val giftDao = db.giftIconDao()
    private val processedDao = db.processedItemDao()
    private val sendDao = db.sendRecordDao()

    fun observeVault(statusFilter: Int, query: String): Flow<List<GiftIcon>> =
        giftDao.observeList(statusFilter, query.trim())

    fun observeSummary(): Flow<VaultSummary> {
        val today = DateUtils.todayEpochDay()
        return giftDao.observeSummary(today, today + 30)
    }

    fun observeReviewItems(): Flow<List<GiftIcon>> = giftDao.observeReviewItems()
    fun observeReviewCount(): Flow<Int> = giftDao.observeReviewCount()
    fun observeSourceCounts(): Flow<List<SourceCount>> = giftDao.observeSourceCounts()

    fun observeById(id: Long): Flow<GiftIcon?> = giftDao.observeById(id)

    suspend fun getById(id: Long): GiftIcon? = giftDao.getById(id)

    fun observeSendRecords(id: Long): Flow<List<SendRecord>> = sendDao.observeByGiftIcon(id)

    /** 보낸 기록을 남기고, 내가 더 쓸 수 없으니 사용 완료로 바꾼다. */
    suspend fun recordSend(id: Long, channel: String, recipient: String) {
        val now = DateUtils.nowMillis()
        sendDao.insert(SendRecord(giftIconId = id, channel = channel, recipient = recipient, sentAt = now))
        giftDao.setStatus(id, GiftIcon.STATUS_USED, now)
    }

    /**
     * 분석 결과를 등록한다.
     * 1) 바코드 번호가 같으면 같은 기프티콘으로 보고 합친다(해상도 더 높은 이미지 유지).
     * 2) 바코드가 없으면 파일 해시로, 해시가 다르면 지각 해시로 비교한다.
     * @param manual 공유하기·직접 추가처럼 사용자 의도가 분명한 입력이면 true. 확인함행에 올리지 않는다.
     */
    suspend fun register(
        analysis: AnalysisResult,
        stored: StoredImage,
        sourceType: String,
        sourceRef: String?,
        receivedAt: Long?,
        manual: Boolean = false,
    ): RegisterOutcome {
        // 바코드 중복 확인
        val barcodeValue = analysis.barcode?.value
        if (!barcodeValue.isNullOrBlank()) {
            val existing = giftDao.findByBarcode(barcodeValue)
            if (existing != null) {
                mergeImage(existing, stored)
                // 확인함에 있던 후보를 사용자가 직접 등록했으면 보관함으로 옮긴다.
                if (manual) giftDao.setNeedsReview(existing.id, false)
                return RegisterOutcome(RegisterResult.MERGED, existing.id)
            }
        }

        // 내용 해시 중복 확인(이미 등록/후보로 처리된 적 있는 그림).
        // 실패·제외 기록은 보관함에 없는 그림이므로 대조하지 않는다(제외된 그림을 공유하기로 직접 등록할 수 있게).
        // 사용자가 지운 그림은 자동 스캔에서만 막고, 직접 등록하면 받는다.
        val dedupeResults = if (manual) DEDUPE_RESULTS else DEDUPE_RESULTS + "deleted"
        val byHash = processedDao.findByContentHash(stored.contentHash)
        if (byHash != null && byHash.result in dedupeResults) {
            imageStore.deleteImages(stored.imagePath, stored.thumbPath)
            return RegisterOutcome(RegisterResult.DUPLICATE)
        }

        // 지각 해시 중복 확인(크기만 다른 같은 그림).
        // 바코드가 있으면 건너뛴다: 같은 디자인의 다른 쿠폰(바코드만 다름)은 지각 해시가 같게 나온다.
        if (stored.dhash != 0L && barcodeValue.isNullOrBlank()) {
            val byDhash = processedDao.findByDhash(stored.dhash)
            if (byDhash != null && byDhash.result in dedupeResults) {
                imageStore.deleteImages(stored.imagePath, stored.thumbPath)
                return RegisterOutcome(RegisterResult.DUPLICATE)
            }
        }

        val needsReview = !manual && analysis.decision == AnalysisResult.Decision.REVIEW
        // 과거 내역에서 찾은 쿠폰은 이미 만료됐을 수 있다. 하루 1회 만료 점검을 기다리지 않고 바로 만료로 둔다.
        val alreadyExpired = analysis.expiryEpochDay?.let { it < DateUtils.todayEpochDay() } == true
        val id = giftDao.insert(
            GiftIcon(
                brand = analysis.brand ?: "미분류",
                productName = analysis.productName ?: "",
                barcodeValue = barcodeValue,
                barcodeFormat = analysis.barcode?.formatName,
                expiresOn = analysis.expiryEpochDay,
                amount = analysis.amount,
                status = if (alreadyExpired) GiftIcon.STATUS_EXPIRED else GiftIcon.STATUS_AVAILABLE,
                imagePath = stored.imagePath,
                thumbPath = stored.thumbPath,
                sourceType = sourceType,
                sourceRef = sourceRef,
                receivedAt = receivedAt,
                registeredAt = DateUtils.nowMillis(),
                usedAt = null,
                memo = analysis.giftSender?.let { "보낸 분: $it" } ?: "",
                needsReview = needsReview,
                editedFields = "",
                score = analysis.score,
            )
        )
        return RegisterOutcome(RegisterResult.REGISTERED, id)
    }

    /** 같은 바코드의 기존 항목에 이미지를 합친다. 파일 크기가 더 큰(해상도가 높은) 것을 남긴다. */
    private suspend fun mergeImage(existing: GiftIcon, stored: StoredImage) {
        val existingFile = existing.imagePath?.let { File(it) }
        val newFile = File(stored.imagePath)
        if (existingFile == null || !existingFile.exists() || newFile.length() > existingFile.length()) {
            val oldImage = existing.imagePath
            val oldThumb = existing.thumbPath
            giftDao.update(
                existing.copy(
                    imagePath = stored.imagePath,
                    thumbPath = stored.thumbPath.ifEmpty { existing.thumbPath },
                )
            )
            imageStore.deleteImages(oldImage, oldThumb)
        } else {
            // 기존 이미지가 더 좋으면 새 복사본은 폐기
            imageStore.deleteImages(stored.imagePath, stored.thumbPath)
        }
    }

    /**
     * 공유하기·직접 추가 등록. 사용자 의도가 분명한 입력이므로 점수와 무관하게 등록한다.
     * @return 등록된 건수
     */
    suspend fun addSharedImages(uris: List<Uri>, analyzer: GiftIconAnalyzer): Int {
        var count = 0
        for (uri in uris) {
            val stored = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    imageStore.storeFromStream(input, "share")
                } ?: error("스트림을 열 수 없음")
            }.getOrNull() ?: continue

            val analysis = runCatching {
                analyzer.analyze(stored.imagePath)
            }.getOrNull() ?: AnalysisResult(
                score = 100,
                decision = AnalysisResult.Decision.AUTO,
                barcode = null,
                ocrText = "",
                expiryEpochDay = null,
                brand = null,
                productName = "공유받은 이미지",
                amount = null,
                reasons = emptyList(),
            )

            val outcome = register(
                analysis = analysis,
                stored = stored,
                sourceType = "share",
                sourceRef = uri.toString(),
                receivedAt = DateUtils.nowMillis(),
                manual = true,
            )
            if (outcome.result != RegisterResult.DUPLICATE) count++
        }
        return count
    }

    /** 확인함: "기프티콘 맞아요". 유효기간을 직접 입력하면 함께 저장한다. */
    suspend fun confirmReview(id: Long, expiryText: String?) {
        val item = giftDao.getById(id) ?: return
        var expiresOn = item.expiresOn
        if (!expiryText.isNullOrBlank()) {
            ExpiryParser.parse(expiryText)?.let { expiresOn = it }
        }
        giftDao.update(item.copy(needsReview = false, expiresOn = expiresOn, status = statusFor(item, expiresOn)))
    }

    /** 유효기간을 고치면 만료 여부도 다시 정한다. 사용 완료는 그대로 둔다. */
    private fun statusFor(item: GiftIcon, expiresOn: Long?): Int = when {
        item.status == GiftIcon.STATUS_USED || expiresOn == item.expiresOn -> item.status
        expiresOn != null && expiresOn < DateUtils.todayEpochDay() -> GiftIcon.STATUS_EXPIRED
        else -> GiftIcon.STATUS_AVAILABLE
    }

    /** 확인함: "아니에요". 항목과 이미지를 삭제한다. */
    suspend fun rejectReview(id: Long) {
        val item = giftDao.getById(id) ?: return
        markDeleted(item)
        imageStore.deleteImages(item.imagePath, item.thumbPath)
        giftDao.delete(item)
    }

    /** 지울 그림의 처리 기록을 "deleted"로 바꾼다. 그대로 두면 잘못 지운 쿠폰을 공유하기로 다시 등록할 수 없다. */
    private suspend fun markDeleted(item: GiftIcon) {
        val file = item.imagePath?.let { File(it) }?.takeIf { it.exists() } ?: return
        processedDao.markDeleted(imageStore.sha256(file.readBytes()))
    }

    suspend fun markUsed(id: Long) {
        giftDao.setStatus(id, GiftIcon.STATUS_USED, DateUtils.nowMillis())
    }

    suspend fun markAvailable(id: Long) {
        giftDao.setStatus(id, GiftIcon.STATUS_AVAILABLE, null)
    }

    suspend fun delete(id: Long) {
        val item = giftDao.getById(id) ?: return
        markDeleted(item)
        imageStore.deleteImages(item.imagePath, item.thumbPath)
        giftDao.delete(item)
        sendDao.deleteByGiftIcon(id)
    }

    /** 정보 수정. 고친 필드는 editedFields에 기록해 재스캔이 덮어쓰지 않게 한다. */
    suspend fun updateFields(
        id: Long,
        brand: String,
        productName: String,
        expiryEpochDay: Long?,
        amount: Long?,
        memo: String,
    ) {
        val item = giftDao.getById(id) ?: return
        // 이전에 고친 필드 기록도 유지한다.
        val edited = item.editedFields.split(",").filter { it.isNotBlank() }.toMutableSet()
        if (brand != item.brand) edited += "brand"
        if (productName != item.productName) edited += "productName"
        if (expiryEpochDay != item.expiresOn) edited += "expiresOn"
        if (amount != item.amount) edited += "amount"
        giftDao.update(
            item.copy(
                brand = brand,
                productName = productName,
                expiresOn = expiryEpochDay,
                amount = amount,
                status = statusFor(item, expiryEpochDay),
                memo = memo,
                editedFields = edited.joinToString(","),
            )
        )
    }

    /** 처리 기록 남기기(재검사와 중복 방지). */
    suspend fun recordProcessed(
        sourceId: String,
        sourceKey: String,
        contentHash: String?,
        dhash: Long,
        result: String,
        score: Int,
    ) {
        val retries = processedDao.getRetryCount(sourceId, sourceKey)
        processedDao.upsert(
            ProcessedItem(
                sourceId = sourceId,
                sourceKey = sourceKey,
                contentHash = contentHash,
                dhash = dhash,
                result = result,
                score = score,
                retryCount = retries,
                processedAt = DateUtils.nowMillis(),
            )
        )
    }

    private companion object {
        /** 중복 대조에 쓰는 처리 기록 결과. 보관함·확인함에 들어간 그림만 해당한다. */
        val DEDUPE_RESULTS = setOf("registered", "candidate")
    }
}
