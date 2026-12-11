package com.conkeeper.app.ui.sync

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import com.conkeeper.app.data.local.WatchFolder
import com.conkeeper.app.ui.theme.BrandBlue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.core.content.ContextCompat
import com.conkeeper.app.ConKeeperApp
import com.conkeeper.app.util.DateUtils
import com.conkeeper.app.work.WorkerScheduler
import kotlinx.coroutines.launch

/** 동기화 화면: 소스 on/off, 마지막 동기화, 체크포인트 상태, 감시 폴더. */
@Composable
fun SyncScreen() {
    val app = LocalContext.current.applicationContext as ConKeeperApp
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val settings by app.settingsStore.settingsFlow.collectAsState(initial = null)
    val checkpoints by app.database.syncCheckpointDao().observeAll()
        .collectAsState(initial = emptyList())
    val folders by app.database.watchFolderDao().observeAll()
        .collectAsState(initial = emptyList())

    var showAddFolder by remember { mutableStateOf(false) }
    var showNoPermission by remember { mutableStateOf<String?>(null) }

    // 권한 요청 런처: 거부하면 안내 dialog
    val smsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) showNoPermission = "문자 읽기"
        else scope.launch { app.settingsStore.setMmsEnabled(true) }
    }
    val mediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) showNoPermission = "사진 읽기"
        else scope.launch { app.settingsStore.setKakaoEnabled(true) }
    }

    fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    val mmsPermission =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_SMS else ""
    val mediaPermission =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else ""

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 마지막 동기화 + 지금 동기화
        Card(shape = MaterialTheme.shapes.large) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("마지막 동기화", style = MaterialTheme.typography.labelMedium)
                    val last = settings?.lastSyncAt ?: 0L
                    Text(
                        if (last > 0) DateUtils.formatTimestamp(last) else "아직 없어요",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Button(onClick = { WorkerScheduler.runNow(context) }) { Text("지금 동기화") }
            }
        }

        SectionTitle("가져올 소스")
        settings?.let { s ->
            SourceToggleRow(
                title = "문자(MMS) 첨부 이미지",
                subtitle = "수신함의 MMS에서 기프티콘 사진을 찾아요",
                checked = s.mmsEnabled,
                onCheckedChange = { on ->
                    if (on) {
                        if (mmsPermission.isEmpty() || hasPermission(mmsPermission)) {
                            scope.launch { app.settingsStore.setMmsEnabled(true) }
                        } else {
                            smsLauncher.launch(mmsPermission)
                        }
                    } else {
                        scope.launch { app.settingsStore.setMmsEnabled(false) }
                    }
                },
            )
            HorizontalDivider(thickness = 0.5.dp)
            SourceToggleRow(
                title = "카카오톡 사진함",
                subtitle = "Pictures/KakaoTalk 폴더를 살펴봐요",
                checked = s.kakaoEnabled,
                onCheckedChange = { on ->
                    if (on) {
                        if (mediaPermission.isEmpty() || hasPermission(mediaPermission)) {
                            scope.launch { app.settingsStore.setKakaoEnabled(true) }
                        } else {
                            mediaLauncher.launch(mediaPermission)
                        }
                    } else {
                        scope.launch { app.settingsStore.setKakaoEnabled(false) }
                    }
                },
            )
        }

        // 체크포인트 상태
        if (checkpoints.isNotEmpty()) {
            SectionTitle("소스별 진행 상태")
            checkpoints.forEach { cp ->
                Card(shape = MaterialTheme.shapes.medium) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            cp.sourceId,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            "마지막 실행 ${DateUtils.formatTimestamp(cp.lastRunAt)} · " +
                                "결과: ${cp.lastResult} · 가져온 건수: ${cp.importedCount}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // 감시 폴더
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "추가 감시 폴더",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { showAddFolder = true }) { Text("+ 폴더 추가") }
        }
        if (folders.isEmpty()) {
            Text(
                "카카오톡 외 다른 폴더(예: Download)도 감시할 수 있어요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        folders.forEach { folder ->
            FolderRow(
                folder = folder,
                onToggle = { enabled ->
                    scope.launch {
                        app.database.watchFolderDao().setEnabled(folder.relativePath, enabled)
                    }
                },
                onDelete = {
                    scope.launch { app.database.watchFolderDao().delete(folder.relativePath) }
                },
            )
        }
    }

    // 폴더 추가 dialog
    if (showAddFolder) {
        var path by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddFolder = false },
            title = { Text("감시할 폴더 추가") },
            text = {
                Column {
                    Text(
                        "갤러리 폴더 경로를 입력해요. 예: Pictures/KakaoTalk/2025, Download",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.size(12.dp))
                    OutlinedTextField(
                        value = path,
                        onValueChange = { path = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val normalized = path.trim().trim('/')
                    if (normalized.isNotBlank()) {
                        showAddFolder = false
                        scope.launch {
                            app.database.watchFolderDao().upsert(
                                WatchFolder(
                                    relativePath = normalized,
                                    label = normalized.substringAfterLast('/'),
                                    enabled = true,
                                    addedAt = DateUtils.nowMillis(),
                                ),
                            )
                        }
                    }
                }) { Text("추가") }
            },
            dismissButton = {
                TextButton(onClick = { showAddFolder = false }) { Text("취소") }
            },
        )
    }

    // 권한 거부 안내
    showNoPermission?.let { label ->
        AlertDialog(
            onDismissRequest = { showNoPermission = null },
            title = { Text("권한이 필요해요") },
            text = {
                Text(
                    "'$label' 권한이 없으면 이 소스를 가져올 수 없어요.\n" +
                        "설정 > 앱 > 콘지기에서 직접 허용할 수 있어요.",
                )
            },
            confirmButton = {
                TextButton(onClick = { showNoPermission = null }) { Text("확인") }
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = BrandBlue,
    )
}

@Composable
private fun SourceToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun FolderRow(folder: WatchFolder, onToggle: (Boolean) -> Unit, onDelete: () -> Unit) {
    Card(shape = MaterialTheme.shapes.medium) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(folder.relativePath, style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (folder.enabled) "감시 중" else "일시 중지",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = folder.enabled, onCheckedChange = onToggle)
            TextButton(onClick = onDelete) { Text("삭제", color = MaterialTheme.colorScheme.error) }
        }
    }
}