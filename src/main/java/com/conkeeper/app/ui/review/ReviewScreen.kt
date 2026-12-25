package com.conkeeper.app.ui.review

import android.widget.Toast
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.conkeeper.app.ConKeeperApp
import com.conkeeper.app.analyze.ExpiryParser
import com.conkeeper.app.data.local.GiftIcon
import com.conkeeper.app.ui.common.DDayBadge
import com.conkeeper.app.ui.common.GiftThumb
import com.conkeeper.app.ui.theme.BrandBlue
import kotlinx.coroutines.launch

/**
 * 확인함: 점수가 애매하거나 유효기간을 못 읽은 후보.
 * "기프티콘 맞아요" → 보관함으로, "아니에요" → 삭제.
 */
@Composable
fun ReviewScreen(onOpenDetail: (Long) -> Unit) {
    val app = LocalContext.current.applicationContext as ConKeeperApp
    val scope = rememberCoroutineScope()
    val items by app.giftIconRepository.observeReviewItems()
        .collectAsStateWithLifecycle(initialValue = emptyList())

    // 유효기간을 직접 물어봐야 하는 항목
    var confirmTarget by remember { mutableStateOf<GiftIcon?>(null) }

    if (items.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("✅", fontSize = 40.sp)
            Spacer(Modifier.size(12.dp))
            Text(
                "확인할 항목이 없어요.\n모두 자동 등록됐어요!",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        items(items, key = { it.id }) { item ->
            ReviewRow(
                item = item,
                onConfirm = {
                    if (item.expiresOn == null) {
                        confirmTarget = item
                    } else {
                        scope.launch { app.giftIconRepository.confirmReview(item.id, null) }
                    }
                },
                onReject = { scope.launch { app.giftIconRepository.rejectReview(item.id) } },
                onOpenDetail = { onOpenDetail(item.id) },
            )
            HorizontalDivider(thickness = 0.5.dp)
        }
    }

    confirmTarget?.let { target ->
        val context = LocalContext.current
        var expiryText by remember(target.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { confirmTarget = null },
            title = { Text("유효기간을 알려주세요") },
            text = {
                Column {
                    Text(
                        "만료일을 못 읽었어요. 직접 입력하면 D-day 알림도 받을 수 있어요.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.size(12.dp))
                    OutlinedTextField(
                        value = expiryText,
                        onValueChange = { expiryText = it },
                        label = { Text("예: 2027.03.15") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (expiryText.isNotBlank() && ExpiryParser.parse(expiryText) == null) {
                        Toast.makeText(context, "유효기간을 읽을 수 없어요. 2027.03.15처럼 적어 주세요", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    confirmTarget = null
                    scope.launch { app.giftIconRepository.confirmReview(target.id, expiryText) }
                }) { Text("확인") }
            },
            dismissButton = {
                TextButton(onClick = { confirmTarget = null }) { Text("나중할게요") }
            },
        )
    }
}

@Composable
private fun ReviewRow(
    item: GiftIcon,
    onConfirm: () -> Unit,
    onReject: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GiftThumb(item.thumbPath ?: item.imagePath, size = 64.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    item.productName.ifBlank { item.brand.ifBlank { "인식되지 않은 이미지" } },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.size(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "확신도 ${item.score}점",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (item.expiresOn != null) {
                        Spacer(Modifier.width(6.dp))
                        DDayBadge(item.expiresOn)
                    }
                }
                if (item.brand.isNotBlank() && item.productName.isNotBlank()) {
                    Text(
                        item.brand,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(onClick = onOpenDetail) { Text("이미지 보기") }
        }
        Spacer(Modifier.size(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
            ) { Text("기프티콘 맞아요") }
            OutlinedButton(
                onClick = onReject,
                modifier = Modifier.weight(1f),
            ) { Text("아니에요", color = MaterialTheme.colorScheme.error) }
        }
    }
}