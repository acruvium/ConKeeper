package com.conkeeper.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.conkeeper.app.BuildConfig
import android.widget.Toast
import com.conkeeper.app.ConKeeperApp
import com.conkeeper.app.ui.lock.AppLock
import com.conkeeper.app.ui.theme.BrandBlue
import com.conkeeper.app.work.WorkerScheduler
import kotlinx.coroutines.launch

private val intervalOptions = listOf(1L, 3L, 6L, 12L, 24L)
private val notifyOptions = listOf(
    "30" to "30일 전", "7" to "7일 전", "5" to "5일 전", "3" to "3일 전", "1" to "1일 전", "0" to "당일",
)

/** 설정 화면: 자동 갱신 주기, 만료 알림 시점, 정보. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val app = LocalContext.current.applicationContext as ConKeeperApp
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by app.settingsStore.settingsFlow.collectAsState(initial = null)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 자동 갱신 주기
        Card(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "자동 갱신 주기",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "이 주기로 문자·사진함에서 새 기프티콘을 찾아봐요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(12.dp))
                // 좁은 화면에서 마지막 칩(24시간)이 찌그러지지 않도록 자리가 모자라면 다음 줄로 넘긴다.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    intervalOptions.forEach { hours ->
                        FilterChip(
                            selected = settings?.intervalHours == hours,
                            onClick = {
                                scope.launch {
                                    app.settingsStore.setIntervalHours(hours)
                                }
                                WorkerScheduler.rescheduleSync(context, hours)
                            },
                            label = { Text("${hours}시간") },
                        )
                    }
                }
            }
        }

        // 만료 알림 시점
        Card(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "만료 알림 받기",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "유효기간이 다가오면 알려드려요. 여러 시점 선택 가능.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(12.dp))
                // 선택지가 많아 한 줄에 다 안 들어가면 다음 줄로 넘긴다.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    notifyOptions.forEach { (key, label) ->
                        val selected = settings?.notifyDays?.contains(key) == true
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val current = settings?.notifyDays ?: emptySet()
                                val updated =
                                    if (selected) current - key else current + key
                                scope.launch {
                                    app.settingsStore.setNotifyDays(updated)
                                }
                            },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }

        // 앱 잠금
        Card(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "앱 잠금 (지문)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "앱을 열 때 지문으로 확인해요. 지문이 안 되면 휴대폰 화면 잠금(PIN·패턴)으로 열 수 있어요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings?.appLock == true,
                    onCheckedChange = { on ->
                        if (on && !AppLock.isAvailable(context)) {
                            Toast.makeText(context, "휴대폰 설정에서 지문이나 화면 잠금을 먼저 등록해 주세요", Toast.LENGTH_LONG).show()
                        } else {
                            scope.launch { app.settingsStore.setAppLock(on) }
                        }
                    },
                )
            }
        }

        // 앱 정보
        Card(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "콘지기",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = BrandBlue,
                )
                Text(
                    "모바일에서 동작 — 기프티콘은 폰 밖으로 나가지 않아요.\n" +
                        "버전 ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}