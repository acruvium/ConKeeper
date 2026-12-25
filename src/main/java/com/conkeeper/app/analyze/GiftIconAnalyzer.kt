package com.conkeeper.app.analyze

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 인식된 바코드 한 건. */
data class BarcodeHit(
    val value: String,
    val format: Int,
    val formatName: String,
)

/**
 * 판별·추출 결과.
 * @param score 기프티콘 판정 점수
 * @param decision AUTO=자동 등록, REVIEW=확인함 후보, REJECT=제외
 */
data class AnalysisResult(
    val score: Int,
    val decision: Decision,
    val barcode: BarcodeHit?,
    val ocrText: String,
    val expiryEpochDay: Long?,
    val brand: String?,
    val productName: String?,
    val amount: Long?,
    val reasons: List<String>,
    /** 선물 보낸 사람. MMS 본문의 "From.홍길동", "보내는 분 : 홍길동" 등에서 찾는다. */
    val giftSender: String? = null,
) {
    enum class Decision { AUTO, REVIEW, REJECT }
}

/**
 * 기프티콘 판별과 정보 추출 엔진.
 * 바코드 인식(CODE 128, QR, EAN-13, ITF, PDF417)과 한국어 글자 인식을 모두 기기 안에서 처리한다.
 */
class GiftIconAnalyzer(private val context: Context, private val config: DetectionConfig) {

    private val scanner by lazy {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_CODE_128,
                Barcode.FORMAT_QR_CODE,
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_ITF,
                Barcode.FORMAT_PDF417,
            )
            .build()
        BarcodeScanning.getClient(options)
    }

    private val textRecognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    /**
     * 이미지를 분석한다.
     * @param imagePath 분석할 이미지 파일 경로
     * @param mmsBody MMS 본문(문자 수집이 아닐 때 null)
     * @param sender 발신번호(문자 수집이 아닐 때 null)
     */
    suspend fun analyze(imagePath: String, mmsBody: String? = null, sender: String? = null): AnalysisResult =
        withContext(Dispatchers.IO) {
            val reasons = mutableListOf<String>()

            // 1. 긴 변 2000px 이하로 줄여서 읽기용 비트맵 준비
            val bitmap = decodeScaled(imagePath, MAX_SIDE)
                ?: throw ImageReadException("이미지를 읽을 수 없음: $imagePath")

            // 2. 바코드 인식
            val barcode = try {
                val input = InputImage.fromBitmap(bitmap, 0)
                val codes = Tasks.await(scanner.process(input))
                // 쿠폰 바코드와 앱 설치·안내용 웹 주소 QR이 함께 있으면 쿠폰 바코드를 고른다.
                (codes.firstOrNull { !isWebAddress(it.rawValue.orEmpty()) } ?: codes.firstOrNull())?.let {
                    BarcodeHit(
                        value = it.rawValue.orEmpty(),
                        format = it.format,
                        formatName = formatName(it.format),
                    )
                }
            } catch (e: Exception) {
                null
            }

            // 3. 한국어 글자 인식
            val ocrText = try {
                val input = InputImage.fromBitmap(bitmap, 0)
                val result = Tasks.await(textRecognizer.process(input))
                result.textBlocks.joinToString("\n") { block ->
                    block.lines.joinToString("\n") { line -> line.text }
                }
            } catch (e: Exception) {
                ""
            }
            bitmap.recycle()
            // 4. 점수 산정
            var score = 0
            if (barcode != null && isWebAddress(barcode.value)) {
                // 광고·안내문의 신청용 QR은 웹 주소다. 쿠폰 바코드(번호)로 보지 않는다.
                reasons += "QR이 웹 주소 — 쿠폰 바코드로 보지 않음(+0)"
            } else if (barcode != null) {
                score += config.barcodePoints
                reasons += "바코드/QR 있음(+${config.barcodePoints})"
            }

            val matchedKeywords = config.keywords.filter { ocrText.contains(it) }
            if (matchedKeywords.isNotEmpty()) {
                val points = minOf(
                    matchedKeywords.size * config.keywordPoints,
                    config.keywordMaxPoints,
                )
                score += points
                reasons += "키워드 ${matchedKeywords.joinToString(", ")}(+${points})"
            }

            val expiry = ExpiryParser.parse(ocrText)
            if (expiry != null) {
                score += config.expiryPoints
                reasons += "유효기간 날짜 발견(+${config.expiryPoints})"
            }

            if (mmsBody != null && config.mmsKeywords.any { mmsBody.contains(it) }) {
                score += config.bodyKeywordPoints
                reasons += "MMS 본문에 기프티콘 키워드(+${config.bodyKeywordPoints})"
            }

            if (sender != null && config.senderNumbers.any { normalizeNumber(sender).contains(normalizeNumber(it)) }) {
                score += config.senderPoints
                reasons += "등록된 발송 번호(+${config.senderPoints})"
            }

            // 5. 판정
            val decision = when {
                score >= config.autoRegisterScore -> AnalysisResult.Decision.AUTO
                score >= config.reviewScore -> AnalysisResult.Decision.REVIEW
                else -> AnalysisResult.Decision.REJECT
            }

            // 6. 필드 추출
            val brand = matchBrand(ocrText, mmsBody)
            val productName = extractProductName(ocrText, mmsBody)
            val amount = extractAmount(ocrText, mmsBody)

            AnalysisResult(
                score = score,
                decision = decision,
                barcode = barcode,
                ocrText = ocrText,
                expiryEpochDay = expiry,
                brand = brand,
                productName = productName,
                amount = amount,
                reasons = reasons,
                giftSender = mmsBody?.let { extractGiftSender(it) },
            )
        }

    /** 선물 보낸 사람 이름. 못 찾으면 null. */
    private fun extractGiftSender(body: String): String? {
        for (regex in giftSenderRegexes) {
            val name = regex.find(body)?.groupValues?.get(1)
                ?.trim()
                ?.trimEnd('.', ',', '!', ')', ']')
                ?.trim()
            if (!name.isNullOrEmpty() && name.length <= 20) return name
        }
        return null
    }

    /** 브랜드 사전과 대조해 찾은 브랜드 이름(분류 이름이 아님)을 돌려준다. MMS 본문도 함께 본다. */
    private fun matchBrand(ocrText: String, mmsBody: String?): String? {
        val haystack = buildString {
            append(ocrText)
            if (mmsBody != null) {
                append('\n')
                append(mmsBody)
            }
        }
        for (aliases in config.brands.values) {
            aliases.firstOrNull { haystack.contains(it, ignoreCase = true) }?.let { return it }
        }
        return null
    }

    /**
     * 상품명: 이미지 위쪽의 큰 글자 휴리스틱.
     * OCR 줄 가운데 유효기간·바코드 관련 줄을 제외한 첫 의미 있는 줄을 쓴다.
     */
    private fun extractProductName(ocrText: String, mmsBody: String?): String? {
        // 쿠폰에 "상품명 : 아메리카노 R"처럼 적혀 있으면 그 값을 쓴다(위쪽 배너 문구보다 정확).
        productLabelRegex.find(ocrText)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.length in 2..40 }
            ?.let { return it }

        val skipPatterns = listOf("유효기간", "사용기한", "사용기간", "교환기한", "만료", "바코드", "쿠폰번호", "번호", "http", "www")
        for (rawLine in ocrText.lines()) {
            val line = rawLine.trim()
            if (line.length < 2 || line.length > 40) continue
            if (skipPatterns.any { line.contains(it) }) continue
            if (line.any { it.isDigit() } && line.none { it.isLetter() }) continue
            return line
        }
        // MMS 본문에서 보충
        mmsBody?.lines()?.forEach { rawLine ->
            val line = rawLine.trim()
            if (line.length in 2..40 && config.keywords.none { line.contains(it) }) {
                return line
            }
        }
        return null
    }

    /** 금액형 상품권의 "원" 앞 숫자. */
    private fun extractAmount(ocrText: String, mmsBody: String?): Long? {
        val amountRegex = Regex("""([\d,]{1,12})\s*원""")
        val text = ocrText + "\n" + (mmsBody ?: "")
        val match = amountRegex.find(text) ?: return null
        return match.groupValues[1].replace(",", "").toLongOrNull()
    }

    private fun isWebAddress(value: String): Boolean {
        val v = value.trim().lowercase()
        return v.startsWith("http://") || v.startsWith("https://") || v.startsWith("www.")
    }

    private fun normalizeNumber(number: String): String = number.filter { it.isDigit() }.takeLast(10)

    private fun formatName(format: Int): String = when (format) {
        Barcode.FORMAT_CODE_128 -> "CODE 128"
        Barcode.FORMAT_CODE_39 -> "CODE 39"
        Barcode.FORMAT_CODE_93 -> "CODE 93"
        Barcode.FORMAT_CODABAR -> "Codabar"
        Barcode.FORMAT_QR_CODE -> "QR"
        Barcode.FORMAT_DATA_MATRIX -> "Data Matrix"
        Barcode.FORMAT_EAN_13 -> "EAN-13"
        Barcode.FORMAT_EAN_8 -> "EAN-8"
        Barcode.FORMAT_ITF -> "ITF"
        Barcode.FORMAT_UPC_A -> "UPC-A"
        Barcode.FORMAT_UPC_E -> "UPC-E"
        Barcode.FORMAT_PDF417 -> "PDF417"
        Barcode.FORMAT_AZTEC -> "Aztec"
        else -> "기타"
    }

    /** 긴 변이 maxSide를 넘는 이미지는 비율을 유지해 줄인다. */
    private fun decodeScaled(path: String, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxSide * 2 || bounds.outHeight / sample > maxSide * 2) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeFile(path, options) ?: return null

        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val ratio = maxSide.toFloat() / longest
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
        if (scaled != bitmap) bitmap.recycle()
        return scaled
    }

    companion object {
        private const val MAX_SIDE = 2000

        /** "상품명 : 아메리카노 R" — 글자 사이 공백(상 품 명)과 전각 콜론도 허용한다. */
        private val productLabelRegex = Regex("""상\s*품\s*명\s*[:：]?\s*(.+)""")

        /**
         * 선물 보낸 사람 표기. 위에서부터 먼저 맞는 것을 쓴다.
         * "[보내시는 분의 메시지]" 같은 제목 줄은 콜론이 없으므로 걸리지 않는다.
         */
        private val giftSenderRegexes = listOf(
            Regex("""(?im)^\s*from\s*[.:：]?\s*(\S{1,15})\s*$"""),
            Regex("""보내(?:시는|신|는)\s*분\s*[:：]\s*([^\n]+)"""),
            Regex("""보낸\s*(?:분|사람|이)\s*[:：]\s*([^\n]+)"""),
            Regex("""(\S{1,15})\s*님이\s*(?:보내신|보낸)\s*선물"""),
        )
    }

    class ImageReadException(message: String) : Exception(message)

    /** 파일이 실제로 존재하는지 확인하는 헬퍼. */
    fun imageFile(path: String): File = File(path)
}
