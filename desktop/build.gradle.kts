import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.1.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0"
    id("org.jetbrains.compose") version "1.7.3"
}

val appVersionCode = (findProperty("versionCode") as String?)?.toInt() ?: 1
val appVersionName = (findProperty("versionName") as String?) ?: "1.0.$appVersionCode"
val panelUrl = (findProperty("panelUrl") as String?) ?: ""

kotlin { jvmToolchain(17) }

sourceSets {
    main {
        kotlin.srcDir("../android/shared/src/main/kotlin")     // API панели, профиль, конфиг Xray
        kotlin.srcDir("../android/shared-ui/src/main/kotlin")  // те же экраны, что на Android
        resources.srcDir(layout.buildDirectory.dir("generated/build-info"))
        resources.srcDir("../android/shared-ui/assets")        // кадры 3D-шкафа
    }
}

// версия и адрес панели по умолчанию — в ресурсы (аналог BuildConfig на Android)
val writeBuildInfo by tasks.registering {
    val out = layout.buildDirectory.dir("generated/build-info")
    inputs.property("code", appVersionCode)
    inputs.property("name", appVersionName)
    inputs.property("panel", panelUrl)
    outputs.dir(out)
    doLast {
        val f = out.get().file("voozduh-build.json").asFile
        f.parentFile.mkdirs()
        f.writeText("""{"code":$appVersionCode,"name":"$appVersionName","panel_url":"$panelUrl"}""")
    }
}
tasks.named("processResources") { dependsOn(writeBuildInfo) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("net.java.dev.jna:jna-platform:5.15.0")  // реестр Windows (системный прокси)
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

compose.desktop {
    application {
        mainClass = "com.voozduh.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = "VOOZDUH"
            packageVersion = "1.0.$appVersionCode"
            description = "VOOZDUH VPN"
            vendor = "VOOZDUH"
            includeAllModules = true
            // xray.exe кладёт CI в resources/windows (ядро той же версии, что в Android)
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            windows {
                iconFile.set(project.file("icon.ico"))
                upgradeUuid = "3f6c1d0e-6a3b-4c62-9d55-2b7c0f9a8e41"
                menuGroup = "VOOZDUH"
                shortcut = true
                perUserInstall = true   // в профиль пользователя: без прав администратора, обновление поверх
                dirChooser = false
            }
        }
    }
}

tasks.test { useJUnit() }
