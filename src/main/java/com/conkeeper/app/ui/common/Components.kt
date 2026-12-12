package com.conkeeper.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.conkeeper.app.data.local.GiftIcon
import com.conkeeper.app.ui.theme.ExpiredRed
import com.conkeeper.app.ui.theme.ExpiringOrange
import com.conkeeper.app.util.DateUtils
import java.io.File

/** 상태 라벨. */
fun statusLabel(status: Int): String = when (status) {
    GiftIcon.STATUS_USED -> "사용 완료"
    GiftIcon.STATUS_EXPIRED -> "만료"
    else -> "사용 가능"
}

/** D-day 배지 색: 지남/당일=빨강, 7일 이내=주황, 나머지=회색. */
@Composable
fun dDayColor(days: Long): Color = when {
    days <= 0 -> ExpiredRed
    days <= 7 -> ExpiringOrange
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** 흑백 필터(채도 0). */
private val GrayscaleFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** 썸네일. 파일이 없거나 로드 실패하면 회색 박스. grayscale이면 흑백으로 그린다(사용 완료 표시). */
@Composable
fun GiftThumb(
    path: String?,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    corner: Dp = 10.dp,
    grayscale: Boolean = false,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (path != null && File(path).exists()) {
            AsyncImage(
                model = File(path),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = if (grayscale) GrayscaleFilter else null,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Text("🎁", fontSize = (size.value / 2.4).sp)
        }
    }
}

/** D-Day 배지. 유효기간이 없으면 아무것도 그리지 않는다. */
@Composable
fun DDayBadge(expiresOn: Long?, modifier: Modifier = Modifier) {
    if (expiresOn == null) return
    val days = DateUtils.daysUntil(expiresOn)
    Text(
        text = DateUtils.formatDDay(expiresOn),
        color = if (days <= 7) dDayColor(days) else MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}