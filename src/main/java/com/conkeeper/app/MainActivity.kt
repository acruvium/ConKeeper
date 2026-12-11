package com.conkeeper.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.conkeeper.app.ui.ConKeeperRoot
import com.conkeeper.app.ui.theme.ConKeeperTheme

class MainActivity : ComponentActivity() {

    /** 공유하기로 들어온 이미지 URI. Root가 처리 후 비운다. */
    private var sharedUris by mutableStateOf<List<Uri>>(emptyList())

    /** 알림 탭으로 들어온 경우 열 항목 id. */
    private var deepLinkGiftId by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent {
            ConKeeperTheme {
                ConKeeperRoot(
                    sharedUris = sharedUris,
                    onSharedConsumed = { sharedUris = emptyList() },
                    deepLinkGiftId = deepLinkGiftId,
                    onDeepLinkConsumed = { deepLinkGiftId = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = intent.getParcelableExtraCompat<Uri>(Intent.EXTRA_STREAM)
                if (uri != null) sharedUris = listOf(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = intent.getParcelableArrayListExtraCompat<Uri>(Intent.EXTRA_STREAM)
                if (!uris.isNullOrEmpty()) sharedUris = uris
            }
        }
        if (intent.hasExtra(EXTRA_GIFT_ID)) {
            deepLinkGiftId = intent.getLongExtra(EXTRA_GIFT_ID, -1L).takeIf { it > 0 }
        }
    }

    companion object {
        const val EXTRA_GIFT_ID = "extra_gift_id"
    }
}

/** API 수준과 무관하게 parcelable extra를 꺼낸다. */
@Suppress("DEPRECATION")
private inline fun <reified T : android.os.Parcelable> Intent.getParcelableExtraCompat(name: String): T? {
    return if (android.os.Build.VERSION.SDK_INT >= 33) {
        getParcelableExtra(name, T::class.java)
    } else {
        getParcelableExtra(name) as T?
    }
}

@Suppress("DEPRECATION")
private inline fun <reified T : android.os.Parcelable> Intent.getParcelableArrayListExtraCompat(name: String): ArrayList<T>? {
    return if (android.os.Build.VERSION.SDK_INT >= 33) {
        getParcelableArrayListExtra(name, T::class.java)
    } else {
        getParcelableArrayListExtra(name)
    }
}