package com.conkeeper.app

import android.app.Application
import com.conkeeper.app.analyze.DetectionConfig
import com.conkeeper.app.analyze.GiftIconAnalyzer
import com.conkeeper.app.collect.CollectorManager
import com.conkeeper.app.collect.ImageStore
import com.conkeeper.app.data.local.AppDatabase
import com.conkeeper.app.data.prefs.SettingsStore
import com.conkeeper.app.data.repo.GiftIconRepository
import com.conkeeper.app.notify.Notifier
import com.conkeeper.app.work.WorkerScheduler

/**
 * 앱 진입점. 수동 DI 컨테이너 역할을 한다.
 * 의존성이 적은 편이라 Hilt 없이 lazy 싱글톤으로 충분하다.
 */
class ConKeeperApp : Application() {

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val imageStore: ImageStore by lazy { ImageStore(this) }
    val settingsStore: SettingsStore by lazy { SettingsStore(this) }
    val notifier: Notifier by lazy { Notifier(this) }
    val giftIconRepository: GiftIconRepository by lazy {
        GiftIconRepository(this, database, imageStore)
    }

    private val detectionConfig: DetectionConfig by lazy { DetectionConfig.load(this) }
    val analyzer: GiftIconAnalyzer by lazy { GiftIconAnalyzer(this, detectionConfig) }
    val collectorManager: CollectorManager by lazy {
        CollectorManager(this, database, imageStore, settingsStore, notifier)
    }

    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
        WorkerScheduler.scheduleAll(this)
    }
}