// 电脑版（Windows）：独立工程，与手机工程分开构建；分析核心直接引用 ../app/src/main/java（见 build.gradle.kts）
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "FieldAudioAnalyzerDesktop"
