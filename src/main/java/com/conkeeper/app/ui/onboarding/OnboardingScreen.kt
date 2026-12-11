package com.conkeeper.app.ui.onboarding

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.conkeeper.app.ConKeeperApp
import com.conkeeper.app.ui.theme.BrandBlue
import com.conkeeper.app.work.WorkerScheduler
import kotlinx.coroutines.launch

private val scanOptions = listOf(
    -1L to "전체",
    90L to "최근 90일",
    30L to "최근 30일",
)

/** API 33+는 READ_MEDIA_IMAGES, 그 이전은 READ_EXTERNAL_STORAGE. */
private fun permissionMedia(): String =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
    else Manifest.permission.READ_EXTERNAL_STORAGE

/**
 * 온보딩: 간략 안내 → 초기 스캔 범위 → 권한 요청 → 첫 스캔 예약.
 */
@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    val app = LocalContext.current.applicationContext as ConKeeperApp
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var scanDays by remember { mutableStateOf(-1L) }
    var granted by remember { mutableStateOf(setOf<String>()) }

    val smsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { if (it) granted = granted + Manifest.permission.READ_SMS }
    val mediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { if (it) granted = granted + permissionMedia() }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { if (it) granted = granted + Manifest.permission.POST_NOTIFICATIONS }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("🎁", fontSize = 48.sp)
        Text(
            "문자와 사진함에 흩어진\n기프티콘을 한곳에서 관리해요",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            "콘지기가 MMS와 카카오톡 사진함에서 기프티콘 사진을 찾아\n" +
                "유효기간을 읽고 D-day로 알려줘요. 모든 처리는 폰 안에서만 이뤄요.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Card(shape = MaterialTheme.shapes.large) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("첫 스캔 범위", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.size(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    scanOptions.forEach { (days, label) ->
                        FilterChip(
                            selected = scanDays == days,
                            onClick = { scanDays = days },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }

        // 권한
        Card(shape = MaterialTheme.shapes.large) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("권한", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                PermissionRow(
                    label = "문자 읽기 (MMS 첨부 이미지)",
                    granted = Manifest.permission.READ_SMS in granted ||
                        ContextCompat.checkSelfPermission(
                            context, Manifest.permission.READ_SMS,
                        ) == PackageManager.PERMISSION_GRANTED,
                    onRequest = { smsLauncher.launch(Manifest.permission.READ_SMS) },
                )
                PermissionRow(
                    label = "사진 읽기 (카카오톡 사진함)",
                    granted = permissionMedia() in granted ||
                        ContextCompat.checkSelfPermission(
                            context, permissionMedia(),
                        ) == PackageManager.PERMISSION_GRANTED,
                    onRequest = { mediaLauncher.launch(permissionMedia()) },
                )
                PermissionRow(
                    label = "알림 (만료 임박 안내)",
                    granted = Manifest.permission.POST_NOTIFICATIONS in granted ||
                        ContextCompat.checkSelfPermission(
                            context, Manifest.permission.POST_NOTIFICATIONS,
                        ) == PackageManager.PERMISSION_GRANTED,
                    onRequest = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                )
                Text(
                    "권한 없이도 공유하기로는 기프티콘을 등록할 수 있어요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Button(
            onClick = {
                scope.launch {
                    app.settingsStore.setInitialScanDays(scanDays)
                    app.settingsStore.setOnboarded(true)
                    WorkerScheduler.scheduleFirstSync(context)
                    onFinished()
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        ) { Text("시작하기", fontSize = 16.sp) }

        TextButton(onClick = onFinished) {
            Text("나중에 하기", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onRequest: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        if (granted) {
            Text("✓ 허용됨", color = BrandBlue, style = MaterialTheme.typography.labelLarge)
        } else {
            TextButton(onClick = onRequest) { Text("허용") }
        }
    }
}