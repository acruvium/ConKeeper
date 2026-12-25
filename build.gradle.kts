import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application") version "8.13.0"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
    id("com.google.devtools.ksp") version "2.0.21-1.0.28"
}

android {
    // ── 공용 디버그 서명키 ─────────────────────────────────────────────
    // PC마다 다른 ~/.android/debug.keystore 대신 D1_key/debug.keystore 하나로 서명한다.
    // 찾는 순서: gradle 속성 sharedDebugKeystore / 환경변수 SHARED_DEBUG_KEYSTORE
    //          → 상위 폴더의 D1_key/debug.keystore → F:/Projects/D1_key/debug.keystore
    signingConfigs.getByName("debug") {
        val sharedDebugKeystore = (providers.gradleProperty("sharedDebugKeystore").orNull
            ?: System.getenv("SHARED_DEBUG_KEYSTORE"))?.let { file(it) }
            ?: generateSequence(rootDir) { it.parentFile }
                .map { File(it, "D1_key/debug.keystore") }.firstOrNull { it.isFile }
            ?: File("F:/Projects/D1_key/debug.keystore").takeIf { it.isFile }
            ?: throw GradleException(
                "공용 디버그 키(D1_key/debug.keystore)를 찾지 못했습니다. " +
                    "F:/Projects/D1_key/debug.keystore 를 두거나 -PsharedDebugKeystore=<경로> 로 지정하세요."
            )
        storeFile = sharedDebugKeystore
        storePassword = "android"
        keyAlias = "androiddebugkey"
        keyPassword = "android"
    }

    namespace = "com.conkeeper.app"
    // Android 17(API 37.0) 플랫폼은 새 마이너 버전 체계라 AGP 8.13이 인식하지 못함 → 36 기준
    compileSdk = 36

    defaultConfig {
        applicationId = "com.conkeeper.app"
        minSdk = 35
        targetSdk = 36
        versionCode = 10
        versionName = "1.2.2"
    }

    // 릴리스 서명: keystore.properties가 있으면 전용 릴리스 키 사용,
    // 없으면(다른 PC 등) 빌드 지속을 위해 디버그 키로 대체한다.
    signingConfigs {
        val keystoreProps = file("keystore.properties")
        if (keystoreProps.exists()) {
            val props = Properties()
            FileInputStream(keystoreProps).use { props.load(it) }
            create("release") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 플레이스토어 배포 없이 APK 직접 설치가 목적 — 전용 릴리스 키로 서명한다.
            signingConfig = if (signingConfigs.findByName("release") != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile("src/main/AndroidManifest.xml")
            java.srcDirs("src/main/java")
            res.srcDirs("src/main/res")
            assets.srcDirs("src/main/assets")
        }
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/DEPENDENCIES",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
        )
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")

    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Room
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // DataStore(설정)
    implementation("androidx.datastore:datastore-preferences:1.1.2")

    // WorkManager(주기 갱신)
    implementation("androidx.work:work-runtime-ktx:2.10.3")

    // ML Kit - 기기 내 처리, 네트워크 불필요
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")

    // 이미지 로딩
    implementation("io.coil-kt:coil-compose:2.7.0")

    // 앱 잠금
    implementation("androidx.biometric:biometric:1.1.0")

    // 바코드 렌더링(상세·큰 보기)
    implementation("com.google.zxing:core:3.5.3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}