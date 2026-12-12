package com.conkeeper.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.conkeeper.app.ui.ConKeeperRoot
import com.conkeeper.app.ui.lock.AppLock
import com.conkeeper.app.ui.lock.LockScreen
import com.conkeeper.app.ui.theme.ConKeeperTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 지문 확인(BiometricPrompt)을 띄우려면 FragmentActivity여야 한다. */
class MainActivity : FragmentActivity() {

    private enum class LockState { CHECKING, LOCKED, UNLOCKED }

    /** CHECKING 동안은 빈 화면 — 잠금 설정을 읽기 전에 보관함이 비치지 않게 한다. */
    private var lockState by mutableStateOf(LockState.CHECKING)

    /** 마지막으로 화면에서 벗어난 시각(ms). 0이면 아직 없음. */
    private var backgroundAt = 0L

    private lateinit var biometricPrompt: BiometricPrompt

    /** 공유하기로 들어온 이미지 URI. Root가 처리 후 비운다. */
    private var sharedUris by mutableStateOf<List<Uri>>(emptyList())

    /** 알림 탭으로 들어온 경우 열 항목 id. */
    private var deepLinkGiftId by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 화면 회전 등으로 다시 만들어질 때는 잠금 해제 상태를 이어받는다(유예 시간 판단은 onStart).
        if (savedInstanceState?.getBoolean(STATE_UNLOCKED) == true) {
            lockState = LockState.UNLOCKED
            backgroundAt = savedInstanceState.getLong(STATE_BACKGROUND_AT)
        }
        biometricPrompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    lockState = LockState.UNLOCKED
                }
                // 취소·실패 시에는 잠금 화면에 남는다. 화면의 버튼으로 다시 시도한다.
            },
        )
        handleIntent(intent)
        setContent {
            ConKeeperTheme {
                when (lockState) {
                    LockState.CHECKING -> Unit
                    LockState.LOCKED -> LockScreen(onUnlockClick = ::authenticate)
                    LockState.UNLOCKED -> ConKeeperRoot(
                        sharedUris = sharedUris,
                        onSharedConsumed = { sharedUris = emptyList() },
                        deepLinkGiftId = deepLinkGiftId,
                        onDeepLinkConsumed = { deepLinkGiftId = null },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // 잠금을 푼 뒤 잠깐 다른 앱에 다녀온 경우는 다시 묻지 않는다.
        if (lockState == LockState.UNLOCKED && System.currentTimeMillis() - backgroundAt < AppLock.GRACE_MS) return
        // 이미 잠금 화면이면 확인 창을 다시 띄우지 않는다. 화면 잠금(PIN) 확인 화면에서 돌아올 때
        // 결과보다 onStart가 먼저 와서 창이 두 번 뜨는 것을 막는다. 잠금 화면의 버튼으로 연다.
        if (lockState == LockState.LOCKED) return
        lifecycleScope.launch {
            val lockOn = (application as ConKeeperApp).settingsStore.settingsFlow.first().appLock
            // 지문·화면 잠금이 모두 지워진 휴대폰이면 확인할 방법이 없으므로 열어 준다(영영 못 여는 일 방지).
            if (lockOn && AppLock.isAvailable(this@MainActivity)) {
                lockState = LockState.LOCKED
                authenticate()
            } else {
                lockState = LockState.UNLOCKED
            }
        }
    }

    override fun onStop() {
        super.onStop()
        backgroundAt = System.currentTimeMillis()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_UNLOCKED, lockState == LockState.UNLOCKED)
        outState.putLong(STATE_BACKGROUND_AT, backgroundAt)
    }

    private fun authenticate() {
        biometricPrompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("콘지기 열기")
                .setSubtitle("지문으로 확인해 주세요")
                .setAllowedAuthenticators(AppLock.AUTHENTICATORS)
                .build(),
        )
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

        private const val STATE_UNLOCKED = "state_unlocked"
        private const val STATE_BACKGROUND_AT = "state_background_at"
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