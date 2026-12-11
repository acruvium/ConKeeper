package com.conkeeper.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * 앱 설정 저장소(DataStore).
 * 갱신 주기, 알림 시점, 소스 on/off, 온보딩 상태 등을 보관한다.
 */
class SettingsStore(private val context: Context) {

    data class Settings(
        val onboarded: Boolean = false,
        val mmsEnabled: Boolean = true,
        val kakaoEnabled: Boolean = true,
        /** 주기 갱신 간격(시간). 1·3·6·12·24 중 하나. */
        val intervalHours: Long = 6,
        /** 만료 알림 시점(일 전). 0은 당일. */
        val notifyDays: Set<String> = DEFAULT_NOTIFY_DAYS,
        val appLock: Boolean = false,
        /** 첫 스캔 범위(일). -1 = 전체. 온보딩에서 정하며 첫 스캔 후 소진된다. */
        val initialScanDays: Long = -1,
        val lastSyncAt: Long = 0,
    )

    val settingsFlow: Flow<Settings> = context.dataStore.data.map { prefs ->
        Settings(
            onboarded = prefs[KEY_ONBOARDED] ?: false,
            mmsEnabled = prefs[KEY_MMS_ENABLED] ?: true,
            kakaoEnabled = prefs[KEY_KAKAO_ENABLED] ?: true,
            intervalHours = prefs[KEY_INTERVAL_HOURS] ?: 6,
            notifyDays = prefs[KEY_NOTIFY_DAYS] ?: DEFAULT_NOTIFY_DAYS,
            appLock = prefs[KEY_APP_LOCK] ?: false,
            initialScanDays = prefs[KEY_INITIAL_SCAN_DAYS] ?: -1,
            lastSyncAt = prefs[KEY_LAST_SYNC_AT] ?: 0,
        )
    }

    suspend fun setOnboarded(value: Boolean) {
        context.dataStore.edit { it[KEY_ONBOARDED] = value }
    }

    suspend fun setMmsEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_MMS_ENABLED] = value }
    }

    suspend fun setKakaoEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_KAKAO_ENABLED] = value }
    }

    suspend fun setIntervalHours(hours: Long) {
        context.dataStore.edit { it[KEY_INTERVAL_HOURS] = hours }
    }

    suspend fun setNotifyDays(days: Set<String>) {
        context.dataStore.edit { it[KEY_NOTIFY_DAYS] = days }
    }

    suspend fun setAppLock(value: Boolean) {
        context.dataStore.edit { it[KEY_APP_LOCK] = value }
    }

    suspend fun setInitialScanDays(days: Long) {
        context.dataStore.edit { it[KEY_INITIAL_SCAN_DAYS] = days }
    }

    suspend fun setLastSyncAt(time: Long) {
        context.dataStore.edit { it[KEY_LAST_SYNC_AT] = time }
    }

    /** 만료 알림 발송 기록. "giftIconId:epochDay" 형태가 쌓인다. */
    suspend fun addExpiryNotified(ids: List<String>) {
        context.dataStore.edit { prefs ->
            val current = prefs[KEY_EXPIRY_NOTIFIED] ?: emptySet()
            prefs[KEY_EXPIRY_NOTIFIED] = current + ids.toSet()
        }
    }

    suspend fun getExpiryNotified(): Set<String> {
        val prefs = context.dataStore.data.first()
        return prefs[KEY_EXPIRY_NOTIFIED] ?: emptySet()
    }

    /** "처음부터 다시 스캔" 시 오늘자 기록을 지운다. */
    suspend fun clearExpiryNotifiedBefore(day: Long) {
        context.dataStore.edit { prefs ->
            val current = prefs[KEY_EXPIRY_NOTIFIED] ?: emptySet()
            prefs[KEY_EXPIRY_NOTIFIED] = current.filter { it.endsWith(":$day") }.toSet()
        }
    }

    companion object {
        /** 만료 알림 기본 시점(일 전). */
        val DEFAULT_NOTIFY_DAYS = setOf("30", "7", "5", "3", "1", "0")

        private val KEY_ONBOARDED = booleanPreferencesKey("onboarded")
        private val KEY_MMS_ENABLED = booleanPreferencesKey("mms_enabled")
        private val KEY_KAKAO_ENABLED = booleanPreferencesKey("kakao_enabled")
        private val KEY_INTERVAL_HOURS = longPreferencesKey("interval_hours")
        private val KEY_NOTIFY_DAYS = stringSetPreferencesKey("notify_days")
        private val KEY_APP_LOCK = booleanPreferencesKey("app_lock")
        private val KEY_INITIAL_SCAN_DAYS = longPreferencesKey("initial_scan_days")
        private val KEY_LAST_SYNC_AT = longPreferencesKey("last_sync_at")
        private val KEY_EXPIRY_NOTIFIED = stringSetPreferencesKey("expiry_notified")
    }
}