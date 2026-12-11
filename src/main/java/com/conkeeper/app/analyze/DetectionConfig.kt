package com.conkeeper.app.analyze

import android.content.Context
import org.json.JSONObject

/**
 * 기프티콘 판정 기준 설정.
 * assets/detection_config.json 에서 읽으며 코드 수정 없이 고칠 수 있다.
 */
data class DetectionConfig(
    val autoRegisterScore: Int = 70,
    val reviewScore: Int = 40,
    val barcodePoints: Int = 50,
    val keywordPoints: Int = 15,
    val keywordMaxPoints: Int = 45,
    val expiryPoints: Int = 20,
    val bodyKeywordPoints: Int = 20,
    val senderPoints: Int = 20,
    /** 이미지 글자에서 찾는 기프티콘 키워드 */
    val keywords: List<String> = listOf("유효기간", "교환권", "기프티콘", "쿠폰번호", "사용처"),
    /** MMS 본문에서 찾는 기프티콘 키워드 */
    val mmsKeywords: List<String> = listOf("기프티콘", "쿠폰", "교환권", "상품권"),
    /** 기프티콘 발송 번호 목록(등록 시 점수 +20) */
    val senderNumbers: List<String> = emptyList(),
    /** 브랜드 사전: 분류 이름 -> 별칭 목록 */
    val brands: Map<String, List<String>> = emptyMap(),
) {
    companion object {
        fun load(context: Context): DetectionConfig {
            return try {
                context.assets.open("detection_config.json").bufferedReader().use { reader ->
                    parse(JSONObject(reader.readText()))
                }
            } catch (e: Exception) {
                // 설정 파일을 읽을 수 없어도 기본값으로 동작한다.
                DetectionConfig()
            }
        }

        private fun parse(json: JSONObject): DetectionConfig {
            val scoring = json.optJSONObject("scoring") ?: JSONObject()
            val brandsObj = json.optJSONObject("brands") ?: JSONObject()
            val brands = mutableMapOf<String, List<String>>()
            for (key in brandsObj.keys()) {
                val list = brandsObj.optJSONArray(key)
                if (list != null) {
                    brands[key] = (0 until list.length()).map { list.getString(it) }
                }
            }
            fun strList(name: String): List<String> {
                val arr = json.optJSONArray(name) ?: return emptyList()
                return (0 until arr.length()).map { arr.getString(it) }
            }
            return DetectionConfig(
                autoRegisterScore = scoring.optInt("autoRegisterScore", 70),
                reviewScore = scoring.optInt("reviewScore", 40),
                barcodePoints = scoring.optInt("barcodePoints", 50),
                keywordPoints = scoring.optInt("keywordPoints", 15),
                keywordMaxPoints = scoring.optInt("keywordMaxPoints", 45),
                expiryPoints = scoring.optInt("expiryPoints", 20),
                bodyKeywordPoints = scoring.optInt("bodyKeywordPoints", 20),
                senderPoints = scoring.optInt("senderPoints", 20),
                keywords = strList("keywords").ifEmpty { DetectionConfig().keywords },
                mmsKeywords = strList("mmsKeywords").ifEmpty { DetectionConfig().mmsKeywords },
                senderNumbers = strList("senderNumbers"),
                brands = brands,
            )
        }
    }
}