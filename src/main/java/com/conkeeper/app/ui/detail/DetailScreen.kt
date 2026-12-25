package com.conkeeper.app.ui.detail

import android.graphics.Bitmap
import android.telephony.PhoneNumberUtils
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import com.conkeeper.app.analyze.ExpiryParser
import java.text.DecimalFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onEach
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.conkeeper.app.ConKeeperApp
import com.conkeeper.app.collect.MmsCollector
import com.conkeeper.app.data.local.GiftIcon
import com.conkeeper.app.data.local.SendRecord
import com.conkeeper.app.ui.common.statusLabel
import com.conkeeper.app.ui.theme.ExpiringOrange
import com.conkeeper.app.util.DateUtils
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import java.io.File
import kotlinx.coroutines.launch

/** 바코드 문자열 → ZXing 포맷. 알 수 없으면 CODE_128로 그린다. */
private fun toBarcodeFormat(formatName: String?): BarcodeFormat = when (formatName?.uppercase()) {
    "QR_CODE", "QR" -> BarcodeFormat.QR_CODE
    "EAN_13", "EAN13" -> BarcodeFormat.EAN_13
    "ITF" -> BarcodeFormat.ITF
    "PDF_417", "PDF417" -> BarcodeFormat.PDF_417
    else -> BarcodeFormat.CODE_128
}

/** ZXing 비트맵을 안드로이드 비트맵으로 변환. */
private fun toAndroidBitmap(matrix: com.google.zxing.common.BitMatrix): Bitmap {
    val width = matrix.width
    val height = matrix.height
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        for (x in 0 until width) {
            pixels[y * width + x] = if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bmp.setPixels(pixels, 0, width, 0, 0, width, height)
    return bmp
}

private fun sourceLabel(sourceType: String): String = when {
    sourceType == "mms" -> "문자(MMS)"
    sourceType.startsWith("media:") -> "갤러리 (${sourceType.removePrefix("media:")})"
    sourceType == "share" -> "공유하기"
    else -> "직접 추가"
}

/** 발신번호 표시용. 15xx·16xx·18xx 대표번호는 1588-6474처럼, 나머지는 국내 형식으로. */
private fun formatSender(raw: String): String {
    val digits = raw.filter { it.isDigit() }
    if (digits.length == 8 && digits[0] == '1') return "${digits.take(4)}-${digits.drop(4)}"
    return PhoneNumberUtils.formatNumber(raw, "KR") ?: raw
}

/** 상세 화면: 이미지·바코드 큰 보기, 정보 수정, 상태 변경, 삭제. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(id: Long, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as ConKeeperApp
    val scope = rememberCoroutineScope()
    // DB에서 첫 값을 받기 전에는 null이다. 그때 닫아 버리면 화면이 열리자마자 닫히므로,
    // 첫 값을 받은 뒤에도 null일 때(삭제됨·없는 항목)만 닫는다.
    var loaded by remember(id) { mutableStateOf(false) }
    val itemFlow = remember(id) {
        app.giftIconRepository.observeById(id).onEach { loaded = true }
    }
    val item by itemFlow.collectAsStateWithLifecycle(initialValue = null)
    val sendRecords by remember(id) { app.giftIconRepository.observeSendRecords(id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    var showDeleteDialog by remember { mutableStateOf(false) }

    // 보내기: 문자 앱·카카오톡에서 돌아오면 보냈는지 묻는다(실제로 보냈는지는 알 수 없으므로 물어본다).
    // 보냈다고 하면 보낸 기록을 남기고 사용 완료로 바꾼다.
    val context = LocalContext.current
    var sendChannel by rememberSaveable { mutableStateOf(SendChannel.MMS) }
    var sendStartedAt by rememberSaveable { mutableStateOf(0L) }
    var askSent by rememberSaveable { mutableStateOf(false) }
    var recipient by rememberSaveable { mutableStateOf("") }
    val sendLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        askSent = true
        // 문자로 보냈으면 방금 보낸 문자의 받는 번호를 찾아 미리 채운다.
        if (sendChannel == SendChannel.MMS) {
            scope.launch {
                MmsCollector(context).findSentRecipient(sendStartedAt)?.let { recipient = formatSender(it) }
            }
        }
    }

    val current = item
    if (current == null) {
        if (loaded) LaunchedEffect(Unit) { onBack() }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(current.productName.ifBlank { "기프티콘" }, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            DetailImage(current)
            DetailStatusRow(current)
            BarcodeView(current)
            EditForm(current) { fields ->
                scope.launch {
                    app.giftIconRepository.updateFields(
                        id = current.id,
                        brand = fields.brand,
                        productName = fields.productName,
                        expiryEpochDay = fields.expiryEpochDay,
                        amount = fields.amount,
                        memo = fields.memo,
                    )
                }
            }
            DetailActions(current, onDeleteClick = { showDeleteDialog = true })
            if (current.status == GiftIcon.STATUS_AVAILABLE && current.imagePath != null) {
                SendActions { channel ->
                    scope.launch {
                        val uri = GiftSend.prepareImage(context, current.imagePath)
                        if (uri == null) {
                            Toast.makeText(context, "이미지를 읽을 수 없어요", Toast.LENGTH_SHORT).show()
                            return@launch
                        }
                        sendChannel = channel
                        sendStartedAt = System.currentTimeMillis()
                        recipient = ""
                        try {
                            sendLauncher.launch(GiftSend.buildIntent(context, uri, channel))
                        } catch (e: ActivityNotFoundException) {
                            val target = if (channel == SendChannel.KAKAO) "카카오톡이" else "문자 앱이"
                            Toast.makeText(context, "$target 설치돼 있지 않아요", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            SendHistoryCard(sendRecords)
            SourceCard(current)
        }
    }

    if (askSent) {
        AlertDialog(
            onDismissRequest = { askSent = false },
            title = { Text("기프티콘을 보냈나요?") },
            text = {
                Column {
                    Text("보냈다면 보낸 기록을 남기고 «사용 완료»로 바꿔 더는 쓸 수 없게 해요.")
                    Spacer(Modifier.size(12.dp))
                    OutlinedTextField(
                        value = recipient,
                        onValueChange = { recipient = it },
                        label = { Text("받는 사람 (선택)") },
                        placeholder = { Text("이름이나 번호") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askSent = false
                    val to = recipient.trim()
                    scope.launch { app.giftIconRepository.recordSend(current.id, sendChannel.name, to) }
                }) { Text("보냈어요") }
            },
            dismissButton = {
                TextButton(onClick = { askSent = false }) { Text("안 보냈어요") }
            },
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("이 기프티콘을 삭제할까요?") },
            text = { Text("이미지와 정보가 함께 삭제됩니다. 되돌릴 수 없어요.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    scope.launch {
                        app.giftIconRepository.delete(current.id)
                        onBack()
                    }
                }) { Text("삭제", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("취소") }
            },
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
        Text(value, style = MaterialTheme.typography.labelMedium)
    }
}

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 5f
private const val ZOOM_STEP = 1.5f

/**
 * 원본 이미지를 크게 보여준다. 두 손가락으로 벌리거나 오므려 확대·축소하고,
 * 확대한 상태에서는 한 손가락으로 끌어 옮긴다. 우측 하단 버튼으로도 확대·축소.
 * 확대하지 않았을 때 한 손가락으로 끌면 화면이 스크롤되도록 그 동작은 가로채지 않는다.
 */
@Composable
private fun DetailImage(item: GiftIcon) {
    var scale by remember(item.id) { mutableFloatStateOf(MIN_ZOOM) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    // centroid·pan은 박스 가운데 기준 좌표. 손가락 사이 지점이 제자리에 있도록 확대한다.
    fun zoomBy(zoom: Float, centroid: Offset = Offset.Zero, pan: Offset = Offset.Zero) {
        val newScale = (scale * zoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val moved = centroid - (centroid - offset) * (newScale / scale) + pan
        // 이미지가 박스 밖으로 밀려나 빈 곳이 보이지 않게 이동 범위를 제한한다.
        val maxX = boxSize.width * (newScale - 1f) / 2f
        val maxY = boxSize.height * (newScale - 1f) / 2f
        offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
        scale = newScale
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(280.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        val path = item.imagePath
        if (path != null && File(path).exists()) {
            AsyncImage(
                model = File(path),
                contentDescription = "기프티콘 이미지",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { boxSize = it }
                    .pointerInput(item.id) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                val fingers = event.changes.count { it.pressed }
                                if (fingers >= 2 || scale > MIN_ZOOM) {
                                    val center = Offset(size.width / 2f, size.height / 2f)
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    zoomBy(
                                        zoom = event.calculateZoom(),
                                        centroid = if (centroid.isSpecified) centroid - center else Offset.Zero,
                                        pan = event.calculatePan(),
                                    )
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalIconButton(
                    onClick = { zoomBy(1f / ZOOM_STEP) },
                    enabled = scale > MIN_ZOOM,
                ) { Icon(Icons.Filled.ZoomOut, contentDescription = "축소") }
                FilledTonalIconButton(
                    onClick = { zoomBy(ZOOM_STEP) },
                    enabled = scale < MAX_ZOOM,
                ) { Icon(Icons.Filled.ZoomIn, contentDescription = "확대") }
            }
        } else {
            Text("이미지가 없습니다", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 상태 칩 + 만료일/D-day. */
@Composable
private fun DetailStatusRow(item: GiftIcon) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AssistChip(onClick = {}, label = { Text(statusLabel(item.status)) })
        if (item.expiresOn != null) {
            val days = DateUtils.daysUntil(item.expiresOn)
            AssistChip(
                onClick = {},
                label = {
                    Text("${DateUtils.formatDDay(item.expiresOn)} · ${DateUtils.formatEpochDay(item.expiresOn)}")
                },
            )
            if (days in 0..30 && item.status == GiftIcon.STATUS_AVAILABLE) {
                Text(
                    if (days == 0L) "오늘 만료!" else "곧 만료돼요",
                    color = ExpiringOrange,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/** 사용 완료 / 사용 가능 전환 + 삭제 버튼. */
@Composable
private fun DetailActions(item: GiftIcon, onDeleteClick: () -> Unit) {
    val app = LocalContext.current.applicationContext as ConKeeperApp
    val scope = rememberCoroutineScope()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (item.status == GiftIcon.STATUS_AVAILABLE) {
            Button(
                onClick = { scope.launch { app.giftIconRepository.markUsed(item.id) } },
                modifier = Modifier.weight(1f),
            ) { Text("사용 완료로 표시") }
        } else {
            OutlinedButton(
                onClick = { scope.launch { app.giftIconRepository.markAvailable(item.id) } },
                modifier = Modifier.weight(1f),
            ) { Text("사용 가능으로") }
        }
        OutlinedButton(
            onClick = onDeleteClick,
            modifier = Modifier.weight(1f),
        ) { Text("삭제", color = MaterialTheme.colorScheme.error) }
    }
}

/** 다른 사람에게 보내기. 받은 정보 없이 쿠폰 이미지만 보낸다. */
@Composable
private fun SendActions(onSend: (SendChannel) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SendChannel.entries.forEach { channel ->
            OutlinedButton(
                onClick = { onSend(channel) },
                modifier = Modifier.weight(1f),
            ) { Text(channel.label) }
        }
    }
}

/** 보낸 기록 카드. 받는 사람, 보낸 경로와 시각. 기록이 없으면 그리지 않는다. */
@Composable
private fun SendHistoryCard(records: List<SendRecord>) {
    if (records.isEmpty()) return
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("보낸 기록", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            records.forEach { record ->
                val channel = SendChannel.entries.find { it.name == record.channel }?.shortLabel ?: record.channel
                Spacer(Modifier.size(8.dp))
                Text(
                    record.recipient.ifBlank { "받는 사람 미입력" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "$channel · ${DateUtils.formatTimestamp(record.sentAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 출처/등록 메타데이터 카드. */
@Composable
private fun SourceCard(item: GiftIcon) {
    val context = LocalContext.current
    // 문자 출처는 sourceRef("메시지 {id}")로 문자 저장소에서 보낸 번호를 찾는다. 못 찾으면 표시하지 않는다.
    val sender by produceState<String?>(null, item.id) {
        val messageId = item.sourceRef?.removePrefix("메시지 ")?.toLongOrNull()
        value = if (item.sourceType == "mms" && messageId != null) {
            MmsCollector(context).findSender(messageId)?.let(::formatSender)
        } else {
            null
        }
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            InfoLine("출처", sourceLabel(item.sourceType) + (sender?.let { " · $it" } ?: ""))
            item.sourceRef?.takeIf { it.isNotBlank() }?.let { InfoLine("원본 참조", it) }
            item.receivedAt?.let { InfoLine("수신 시각", DateUtils.formatTimestamp(it)) }
            InfoLine("등록 시각", DateUtils.formatTimestamp(item.registeredAt))
            InfoLine("판정 점수", "${item.score}점")
        }
    }
}

/** 바코드/QR을 ZXing으로 다시 그려서 보여준다. */
@Composable
private fun BarcodeView(item: GiftIcon) {
    val value = item.barcodeValue
    if (value.isNullOrBlank()) return

    val bitmap = remember(value, item.barcodeFormat) {
        runCatching {
            val format = toBarcodeFormat(item.barcodeFormat)
            val isQr = format == BarcodeFormat.QR_CODE
            val matrix = MultiFormatWriter().encode(
                value, format,
                if (isQr) 320 else 560,
                if (isQr) 320 else 140,
            )
            toAndroidBitmap(matrix)
        }.getOrNull()
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "바코드",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text("바코드를 그릴 수 없어요", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.size(8.dp))
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!item.barcodeFormat.isNullOrBlank()) {
                Text(
                    item.barcodeFormat,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 수정 가능한 정보 모음. */
data class DetailFields(
    val brand: String,
    val productName: String,
    val expiryEpochDay: Long?,
    val amount: Long?,
    val memo: String,
)

/** 기프티콘 정보 수정 폼. AI가 추론한 필드는 '수정됨' 배지로 표시. */
@Composable
private fun EditForm(item: GiftIcon, onSave: (DetailFields) -> Unit) {
    var brand by remember(item.id) { mutableStateOf(item.brand) }
    var product by remember(item.id) { mutableStateOf(item.productName) }
    var expiryText by remember(item.id) {
        mutableStateOf(item.expiresOn?.let { DateUtils.formatEpochDay(it) } ?: "")
    }
    var amountText by remember(item.id) {
        mutableStateOf(item.amount?.let { DecimalFormat("#,##0").format(it) } ?: "")
    }
    var memo by remember(item.id) { mutableStateOf(item.memo) }
    var showSaved by remember { mutableStateOf(false) }

    LaunchedEffect(showSaved) {
        if (showSaved) {
            delay(1500)
            showSaved = false
        }
    }

    val editedFields = item.editedFields.split(",").filter { it.isNotBlank() }.toSet()
    val context = LocalContext.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "정보 수정",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.size(8.dp))
            OutlinedTextField(
                value = brand,
                onValueChange = { brand = it },
                label = { Text("브랜드") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.size(8.dp))
            OutlinedTextField(
                value = product,
                onValueChange = { product = it },
                label = { Text("상품명") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.size(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = expiryText,
                    onValueChange = { expiryText = it },
                    label = { Text("유효기간") },
                    placeholder = { Text("예: 2027.03.15") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("금액(원)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.size(8.dp))
            OutlinedTextField(
                value = memo,
                onValueChange = { memo = it },
                label = { Text("메모") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.size(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        val expiry = ExpiryParser.parse(expiryText)
                        if (expiry == null && expiryText.isNotBlank()) {
                            // 읽을 수 없는 날짜를 그대로 저장하면 원래 있던 유효기간이 지워진다.
                            Toast.makeText(context, "유효기간을 읽을 수 없어요. 2027.03.15처럼 적어 주세요", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        onSave(
                            DetailFields(
                                brand = brand.trim(),
                                productName = product.trim(),
                                expiryEpochDay = expiry,
                                amount = amountText.filter { it.isDigit() }.toLongOrNull(),
                                memo = memo.trim(),
                            ),
                        )
                        showSaved = true
                    },
                ) { Text("저장") }
                if (showSaved) {
                    Text(
                        "저장했어요",
                        style = MaterialTheme.typography.labelMedium,
                        color = ExpiringOrange,
                    )
                }
            }
            val editedLabels = buildList {
                if ("brand" in editedFields) add("브랜드")
                if ("productName" in editedFields) add("상품명")
                if ("expiresOn" in editedFields) add("유효기간")
                if ("amount" in editedFields) add("금액")
            }
            if (editedLabels.isNotEmpty()) {
                Text(
                    "직접 수정한 항목: ${editedLabels.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}