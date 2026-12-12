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
import androidx.compose.material3.Switch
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.conkeeper.app.collect.MediaStoreCollector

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
                Card(shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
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

    // 폴더 추가: 사진이 있는 폴더를 트리로 보여 주고 눌러서 고른다.
    if (showAddFolder) {
        FolderTreeDialog(
            watched = folders.map { it.relativePath }.toSet(),
            onDismiss = { showAddFolder = false },
            onSelect = { path ->
                showAddFolder = false
                scope.launch {
                    app.database.watchFolderDao().upsert(
                        WatchFolder(
                            relativePath = path,
                            label = path.substringAfterLast('/'),
                            enabled = true,
                            addedAt = DateUtils.nowMillis(),
                        ),
                    )
                }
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

/** 폴더 트리의 한 줄. count는 하위 폴더까지 합친 사진 수. */
private data class FolderNode(
    val path: String,
    val name: String,
    val depth: Int,
    val count: Int,
    val hasChildren: Boolean,
)

/** 폴더별 사진 수 → 부모 폴더까지 채운 트리 순서 목록. */
private fun buildFolderNodes(counts: Map<String, Int>): List<FolderNode> {
    val all = mutableSetOf<String>()
    for (path in counts.keys) {
        val parts = path.split('/')
        for (i in 1..parts.size) all += parts.take(i).joinToString("/")
    }
    // 구분자를 가장 작은 문자로 바꿔 정렬하면 부모 바로 뒤에 자식이 온다.
    return all.sortedBy { it.replace('/', '\u0000').lowercase() }.map { path ->
        FolderNode(
            path = path,
            name = path.substringAfterLast('/'),
            depth = path.count { it == '/' },
            count = counts.entries.sumOf { (k, v) -> if (k == path || k.startsWith("$path/")) v else 0 },
            hasChildren = all.any { it.startsWith("$path/") },
        )
    }
}

/**
 * 감시 폴더 고르기. 사진이 들어 있는 폴더만 트리로 보여 준다.
 * ▸를 누르면 하위 폴더를 펼치고, 폴더 이름을 누르면 그 폴더(하위 폴더 포함)를 감시한다.
 */
@Composable
private fun FolderTreeDialog(
    watched: Set<String>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val context = LocalContext.current
    var nodes by remember { mutableStateOf<List<FolderNode>?>(null) }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(Unit) {
        nodes = buildFolderNodes(MediaStoreCollector(context).listImageFolders())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("감시할 폴더 선택") },
        text = {
            val list = nodes
            when {
                list == null -> Text("폴더를 찾는 중이에요…")
                list.isEmpty() -> Text(
                    "사진이 있는 폴더를 찾지 못했어요.\n사진 읽기 권한이 켜져 있는지 확인해 주세요.",
                )
                else -> {
                    // 조상 폴더가 모두 펼쳐진 줄만 보인다.
                    val visible = list.filter { node ->
                        val parts = node.path.split('/')
                        (1 until parts.size).all { i -> parts.take(i).joinToString("/") in expanded }
                    }
                    LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                        items(visible, key = { it.path }) { node ->
                            FolderTreeRow(
                                node = node,
                                isExpanded = node.path in expanded,
                                isWatched = node.path in watched,
                                onToggle = {
                                    expanded = if (node.path in expanded) expanded - node.path
                                    else expanded + node.path
                                },
                                onSelect = { onSelect(node.path) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
private fun FolderTreeRow(
    node: FolderNode,
    isExpanded: Boolean,
    isWatched: Boolean,
    onToggle: () -> Unit,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (node.depth * 16).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clickable(enabled = node.hasChildren, onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            if (node.hasChildren) Text(if (isExpanded) "▾" else "▸", fontSize = 18.sp)
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(enabled = !isWatched, onClick = onSelect)
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "📁 ${node.name}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (isWatched) "감시 중" else "${node.count}장",
                style = MaterialTheme.typography.labelSmall,
                color = if (isWatched) BrandBlue else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
