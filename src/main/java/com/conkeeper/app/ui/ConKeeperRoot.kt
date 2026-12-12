package com.conkeeper.app.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import com.conkeeper.app.ConKeeperApp
import com.conkeeper.app.ui.detail.DetailScreen
import com.conkeeper.app.ui.onboarding.OnboardingScreen
import com.conkeeper.app.ui.review.ReviewScreen
import com.conkeeper.app.ui.settings.SettingsScreen
import com.conkeeper.app.ui.sync.SyncScreen
import com.conkeeper.app.ui.vault.VaultScreen

/**
 * 앱 루트. 온보딩 → 메인(하단 내비: 보관함/확인함/동기화/설정).
 * 공유하기로 들어온 URI와 알림 딥링크를 처리한다.
 */
@Composable
fun ConKeeperRoot(
    sharedUris: List<Uri>,
    onSharedConsumed: () -> Unit,
    deepLinkGiftId: Long?,
    onDeepLinkConsumed: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as ConKeeperApp
    val settings by app.settingsStore.settingsFlow.collectAsState(initial = null)
    val snackbarHostState = remember { SnackbarHostState() }

    // 공유하기로 들어온 이미지들 등록
    LaunchedEffect(sharedUris) {
        if (sharedUris.isNotEmpty()) {
            val count = app.giftIconRepository.addSharedImages(sharedUris, app.analyzer)
            snackbarHostState.showSnackbar(
                if (count > 0) "공유한 이미지 ${count}장을 등록했어요"
                else "등록할 수 없어요. 이미 보관함에 있을 수 있어요.",
            )
            onSharedConsumed()
        }
    }

    val current = settings
    when {
        current == null -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) { CircularProgressIndicator() }

        !current.onboarded -> OnboardingScreen(onFinished = {})

        else -> MainShell(
            snackbarHostState = snackbarHostState,
            deepLinkGiftId = deepLinkGiftId,
            onDeepLinkConsumed = onDeepLinkConsumed,
        )
    }
}

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("보관함", Icons.Default.Home),
    Tab("확인함", Icons.Default.Inbox),
    Tab("동기화", Icons.Default.Sync),
    Tab("설정", Icons.Default.Settings),
)

@Composable
private fun MainShell(
    snackbarHostState: SnackbarHostState,
    deepLinkGiftId: Long?,
    onDeepLinkConsumed: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as ConKeeperApp
    var tab by remember { mutableIntStateOf(0) }
    var detailId by remember { mutableStateOf<Long?>(null) }
    val reviewCount by app.giftIconRepository.observeReviewCount()
        .collectAsState(initial = 0)

    // 알림 탭으로 들어온 딥링크
    LaunchedEffect(deepLinkGiftId) {
        if (deepLinkGiftId != null) {
            detailId = deepLinkGiftId
            onDeepLinkConsumed()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar {
                    tabs.forEachIndexed { index, tabInfo ->
                        NavigationBarItem(
                            selected = tab == index,
                            onClick = { tab = index },
                            icon = {
                                if (index == 1 && reviewCount > 0) {
                                    BadgedBox(badge = { Badge { Text("$reviewCount") } }) {
                                        Icon(tabInfo.icon, contentDescription = tabInfo.label)
                                    }
                                } else {
                                    Icon(tabInfo.icon, contentDescription = tabInfo.label)
                                }
                            },
                            label = { Text(tabInfo.label) },
                        )
                    }
                }
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
            ) {
                when (tab) {
                    0 -> VaultScreen(onOpenDetail = { detailId = it })
                    1 -> ReviewScreen(onOpenDetail = { detailId = it })
                    2 -> SyncScreen()
                    else -> SettingsScreen()
                }
            }
        }

        // 상세 화면 오버레이
        detailId?.let { giftId ->
            // 시스템 뒤로가기는 앱을 닫지 말고 상세만 닫는다.
            BackHandler { detailId = null }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
            ) {
                DetailScreen(id = giftId, onBack = { detailId = null })
            }
        }
    }
}