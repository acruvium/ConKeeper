package com.conkeeper.app.ui.vault

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.conkeeper.app.ConKeeperApp
import com.conkeeper.app.data.local.GiftIcon
import com.conkeeper.app.data.local.VaultSummary
import com.conkeeper.app.ui.common.DDayBadge
import com.conkeeper.app.ui.common.GiftThumb
import com.conkeeper.app.ui.common.statusLabel
import com.conkeeper.app.ui.theme.ExpiredRed
import com.conkeeper.app.ui.theme.ExpiringOrange
import com.conkeeper.app.util.DateUtils

private val statusFilters = listOf(
    -1 to "전체",
    GiftIcon.STATUS_AVAILABLE to "사용 가능",
    GiftIcon.STATUS_USED to "사용 완료",
    GiftIcon.STATUS_EXPIRED to "만료",
)

/** 보관함 메인: 요약 카드 + 상태 필터 + 검색 + 목록. */
@Composable
fun VaultScreen(onOpenDetail: (Long) -> Unit) {
    val app = LocalContext.current.applicationContext as ConKeeperApp
    var statusFilter by remember { mutableStateOf(-1) }
    var query by remember { mutableStateOf("") }

    val summary by app.giftIconRepository.observeSummary()
        .collectAsStateWithLifecycle(initialValue = VaultSummary(0, 0))
    val items by app.giftIconRepository.observeVault(statusFilter, query)
        .collectAsStateWithLifecycle(initialValue = emptyList())

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SummaryCard("사용 가능", "${summary.usable}장", Modifier.weight(1f), null)
            SummaryCard(
                "30일 내 만료",
                "${summary.expiringSoon}장",
                Modifier.weight(1f),
                if (summary.expiringSoon > 0) ExpiringOrange else null,
            )
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            placeholder = { Text("브랜드, 상품명, 바코드 번호") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            statusFilters.forEach { (value, label) ->
                FilterChip(
                    selected = statusFilter == value,
                    onClick = { statusFilter = value },
                    label = { Text(label) },
                )
            }
        }

        if (items.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("🎁", fontSize = 40.sp)
                Spacer(Modifier.size(12.dp))
                Text(
                    if (query.isBlank() && statusFilter == -1)
                        "아직 기프티콘이 없어요.\n문자나 카카오톡 사진함에서 자동으로 찾아볼게요."
                    else "조건에 맞는 기프티콘이 없어요.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(items, key = { it.id }) { item ->
                    VaultRow(item, onClick = { onOpenDetail(item.id) })
                    HorizontalDivider(thickness = 0.5.dp)
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Color? = null,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(4.dp))
            Text(
                value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = accent ?: MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun VaultRow(item: GiftIcon, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GiftThumb(item.thumbPath ?: item.imagePath, grayscale = item.status == GiftIcon.STATUS_USED)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                item.productName.ifBlank { item.brand.ifBlank { "기프티콘" } },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.size(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.brand.ifBlank { statusLabel(item.status) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.status == GiftIcon.STATUS_AVAILABLE && item.expiresOn != null) {
                    Spacer(Modifier.width(6.dp))
                    DDayBadge(item.expiresOn)
                }
            }
            if (item.amount != null) {
                Text(
                    "${String.format("%,d", item.amount)}원",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            val days = item.expiresOn?.let { DateUtils.daysUntil(it) }
            if (item.status == GiftIcon.STATUS_AVAILABLE && days != null && days <= 30) {
                Text(
                    DateUtils.formatDDay(item.expiresOn!!),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (days <= 7) ExpiringOrange else ExpiredRed,
                )
            } else {
                Text(
                    statusLabel(item.status),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                DateUtils.formatShortDateTime(item.registeredAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}