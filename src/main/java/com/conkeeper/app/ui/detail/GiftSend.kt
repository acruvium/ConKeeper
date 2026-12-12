package com.conkeeper.app.ui.detail

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Telephony
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** 기프티콘을 다른 사람에게 보내는 경로. */
enum class SendChannel(val label: String, val shortLabel: String) {
    MMS("문자로 보내기", "문자"),
    KAKAO("카카오톡으로 보내기", "카카오톡"),
}

/**
 * 기프티콘 보내기.
 * 내가 받은 정보(원래 문자 본문·보낸 분·메모·출처)는 하나도 넣지 않고 쿠폰 이미지만 보낸다.
 * 이미지도 다시 인코딩한 복사본을 써서 원본에 붙어 있을 수 있는 사진 정보(EXIF 등)를 떼어 낸다.
 * 실제 발송은 문자 앱·카카오톡이 하므로 콘지기에는 문자 발송·인터넷 권한이 필요 없다.
 */
object GiftSend {

    private const val KAKAO_PACKAGE = "com.kakao.talk"

    /** 보낼 이미지 복사본을 만들고 공유용 URI를 돌려준다. 원본을 읽지 못하면 null. */
    suspend fun prepareImage(context: Context, imagePath: String): Uri? = withContext(Dispatchers.IO) {
        val bitmap = BitmapFactory.decodeFile(imagePath) ?: return@withContext null
        val dir = File(context.cacheDir, "send").apply { mkdirs() }
        // 지난번에 보낸 복사본은 지운다. 파일 이름에도 원본 정보를 남기지 않는다.
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "gifticon_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bitmap.recycle()
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    /**
     * 보내기 화면을 여는 인텐트. 문자는 기본 문자 앱, 카카오톡은 카카오톡을 바로 연다.
     * 받는 사람은 그 앱에서 고른다. 기본 문자 앱을 알 수 없으면 공유 앱 선택 창을 띄운다.
     */
    fun buildIntent(context: Context, imageUri: Uri, channel: SendChannel): Intent {
        val target = when (channel) {
            SendChannel.MMS -> Telephony.Sms.getDefaultSmsPackage(context)
            SendChannel.KAKAO -> KAKAO_PACKAGE
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, imageUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (target != null) setPackage(target)
        }
        return if (target != null) send else Intent.createChooser(send, channel.label)
    }
}
