// Windows-приложение VOOZDUH: отдельная сборка (Android SDK не нужен); общий код — из ../android/shared*.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}
rootProject.name = "voozduh-desktop"
