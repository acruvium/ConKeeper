package com.conkeeper.app.collect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

/** 저장된 이미지의 파일 경로와 식별 값들. */
data class StoredImage(
    val imagePath: String,
    val thumbPath: String,
    val contentHash: String,
    val dhash: Long,
    val sizeBytes: Long,
)

/**
 * 앱 내부 저장소 이미지 관리.
 * 원본은 files/gifticons/{id}.jpg, 목록용 썸네일은 files/thumbs/{id}.webp 로 저장한다.
 * 원본 문자나 갤러리 파일을 지워도 앱 보관본은 남는다.
 */
class ImageStore(private val context: Context) {

    private val giftDir: File by lazy {
        File(context.filesDir, "gifticons").apply { mkdirs() }
    }
    private val thumbDir: File by lazy {
        File(context.filesDir, "thumbs").apply { mkdirs() }
    }

    /** 바이트 배열을 원본+썸네일로 저장하고 해시를 계산한다. idHint는 파일 이름에 쓴다. */
    fun storeBytes(bytes: ByteArray, idHint: String): StoredImage {
        val safeHint = idHint.filter { it.isLetterOrDigit() }.ifEmpty { "img" }
        val stamp = System.nanoTime()
        val imagePath = File(giftDir, "${safeHint}_$stamp.jpg").absolutePath
        FileOutputStream(imagePath).use { it.write(bytes) }

        val thumbPath = makeThumbnail(imagePath, safeHint, stamp)
        return StoredImage(
            imagePath = imagePath,
            thumbPath = thumbPath,
            contentHash = sha256(bytes),
            dhash = computeDHash(imagePath),
            sizeBytes = bytes.size.toLong(),
        )
    }

    /** Content URI 스트림을 받아 저장한다. */
    fun storeFromStream(stream: InputStream, idHint: String): StoredImage {
        val bytes = stream.readBytes()
        return storeBytes(bytes, idHint)
    }

    /** 파일 경로를 원본 복사본으로 등록한다(공유하기·사진 선택 등 수동 경로용). */
    fun storeFromFile(file: File, idHint: String): StoredImage {
        val bytes = file.readBytes()
        return storeBytes(bytes, idHint)
    }

    private fun makeThumbnail(sourcePath: String, idHint: String, stamp: Long): String {
        val thumbPath = File(thumbDir, "${idHint}_$stamp.webp").absolutePath
        try {
            val options = BitmapFactory.Options().apply { inSampleSize = 4 }
            val decoded = BitmapFactory.decodeFile(sourcePath, options) ?: return ""
            // 긴 변을 THUMB_SIZE 이하로 맞추고 가로세로 비율은 유지한다.
            val ratio = minOf(1f, THUMB_SIZE.toFloat() / maxOf(decoded.width, decoded.height))
            val scaled = Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * ratio).toInt().coerceAtLeast(1),
                (decoded.height * ratio).toInt().coerceAtLeast(1),
                true,
            )
            FileOutputStream(thumbPath).use { out ->
                val ok = scaled.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, out)
                if (!ok) throw IllegalStateException("webp compress failed")
            }
            if (scaled != decoded) {
                scaled.recycle()
                decoded.recycle()
            } else {
                decoded.recycle()
            }
        } catch (e: Exception) {
            // 썸네일 실패는 원본 등록을 막지 않는다.
            return ""
        }
        return thumbPath
    }

    /** 파일 내용 해시(SHA-256). 중복 방지 1순위. */
    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * 지각 해시(dHash 8x8). 크기만 다른 같은 그림을 잡는 데 쓴다.
     * 명세서의 pHash 역할. 해밍 거리가 가까울수록 similar.
     */
    fun computeDHash(path: String): Long {
        return try {
            val options = BitmapFactory.Options().apply { inSampleSize = 8 }
            val bitmap = BitmapFactory.decodeFile(path, options) ?: return 0L
            val small = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
            var hash = 0L
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    val left = grayAt(small, x, y)
                    val right = grayAt(small, x + 1, y)
                    hash = (hash shl 1) or (if (left > right) 1L else 0L)
                }
            }
            if (small != bitmap) {
                small.recycle()
                bitmap.recycle()
            } else {
                bitmap.recycle()
            }
            hash
        } catch (e: Exception) {
            0L
        }
    }

    private fun grayAt(bitmap: Bitmap, x: Int, y: Int): Int {
        val pixel = bitmap.getPixel(x, y)
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    /** dHash 사이 다른 비트 수. 10 이하이면 같은 그림으로 본다. */
    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    fun deleteImages(imagePath: String?, thumbPath: String?) {
        imagePath?.let { runCatching { File(it).delete() } }
        thumbPath?.let { runCatching { File(it).delete() } }
    }

    fun imageFile(path: String): File = File(path)

    companion object {
        private const val THUMB_SIZE = 512
    }
}