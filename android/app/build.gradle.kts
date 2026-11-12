plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreFile: String? = System.getenv("KEYSTORE_FILE")
val appVersionCode = (findProperty("versionCode") as String?)?.toInt() ?: 1
val appVersionName = (findProperty("versionName") as String?) ?: "1.0"

// Номер версии внутри APK (assets/voozduh-version.json): панель читает его при загрузке APK
// и предлагает приложениям «Обновить».
val versionAssetsDir = layout.buildDirectory.dir("generated/version-assets")
val writeVersionAsset by tasks.registering {
    inputs.property("code", appVersionCode)
    inputs.property("name", appVersionName)
    outputs.dir(versionAssetsDir)
    doLast {
        val f = versionAssetsDir.get().file("voozduh-version.json").asFile
        f.parentFile.mkdirs()
        f.writeText("""{"code":$appVersionCode,"name":"$appVersionName"}""")
    }
}

android {
    namespace = "com.voozduh.vpn"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.voozduh.vpn"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        // Адрес панели по умолчанию (можно поменять на экране входа): -PpanelUrl=https://x.sslip.io:8443
        buildConfigField("String", "PANEL_URL", "\"${findProperty("panelUrl") ?: ""}\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        create("release") {
            if (keystoreFile != null) {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS") ?: "voozduh"
                keyPassword = System.getenv("KEY_PASSWORD") ?: System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (keystoreFile != null) "release" else "debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += "jpg" }
    packaging { jniLibs { useLegacyPackaging = true } } // сжатые .so -> APK меньше
    sourceSets["main"].assets.srcDir(versionAssetsDir)
    sourceSets["main"].assets.srcDir("../shared-ui/assets")   // кадры 3D-шкафа (общие с Windows)
    // общий с Windows-приложением код: API панели, профиль, конфиг Xray
    sourceSets["main"].java.srcDir("../shared/src/main/kotlin")
    sourceSets["main"].java.srcDir("../shared-ui/src/main/kotlin")  // общие экраны (Compose)
}

tasks.named("preBuild") { dependsOn(writeVersionAsset) }

dependencies {
    implementation(files("libs/xraycore.aar"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
