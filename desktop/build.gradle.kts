import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
    id("org.jetbrains.compose") version "1.13.0"
}

kotlin { jvmToolchain(17) }

// 分析核心与手机版共用同一份源码（不复制）：只取与 Android 无关的包
sourceSets.main {
    kotlin.srcDir("../app/src/main/java")
    kotlin.include(
        "com/fieldaudio/analyzer/audio/**",
        "com/fieldaudio/analyzer/compare/**",
        "com/fieldaudio/analyzer/dsp/**",
        "com/fieldaudio/analyzer/edit/**",
        "com/fieldaudio/analyzer/library/**",
        "com/fieldaudio/analyzer/project/**",
        "com/fieldaudio/analyzer/ui/LibraryText.kt",
        "com/fieldaudio/analyzer/ui/PaletteArgb.kt",
        "com/fieldaudio/analyzer/ui/FftHolds.kt",
        "com/fieldaudio/analyzer/ui/DiagnosticPanel.kt",
        "com/fieldaudio/analyzer/ui/GuideDemo.kt",
        "com/fieldaudio/analyzer/ui/StarterGuide.kt",
        "com/fieldaudio/analyzer/desktop/**",
    )
    kotlin.exclude("**/audio/Decoder.kt")
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

compose.desktop {
    application {
        mainClass = "com.fieldaudio.analyzer.desktop.MainKt"
        // 仅开发调试：./gradlew run -PappArgs="a.wav|b.wav"
        project.findProperty("appArgs")?.toString()?.split("|")?.let { args(*it.toTypedArray()) }
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "FieldAudioAnalyzer"
            packageVersion = "0.1.0"
            modules("java.desktop", "java.instrument", "jdk.unsupported")
        }
    }
}

// 从引导的合成信号生成供 CPU 环境自检使用的两张差异图。
tasks.register<JavaExec>("cpuFixtures") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.fieldaudio.analyzer.desktop.GuideDemoTestKt")
    args(layout.buildDirectory.dir("cpu-fixtures").get().asFile.path)
}

// 仅测试用：生成演示数据（项目 + 金样 + 缺陷库）和一批 NG 文件，用于手动检查界面
tasks.register<JavaExec>("seedDemo") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.fieldaudio.analyzer.desktop.SeedDemoKt")
    args(project.findProperty("demoDir")?.toString() ?: layout.buildDirectory.dir("demo").get().asFile.path)
}

// 仅测试用：内存里渲染主界面各步骤截图（不弹窗），-PdemoDir 为 seedDemo 的目录，-PshotDir 为输出目录
tasks.register<JavaExec>("uiShots") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.fieldaudio.analyzer.desktop.shots.UiShotsKt")
    args(project.findProperty("demoDir")?.toString() ?: layout.buildDirectory.dir("demo").get().asFile.path,
        project.findProperty("shotDir")?.toString() ?: layout.buildDirectory.dir("shots").get().asFile.path)
}

// 发给用户的包：把 createDistributable 生成的整个文件夹（exe + 自带运行时）压成一个 zip
tasks.register<Zip>("packageWinZip") {
    dependsOn("createDistributable")
    from(layout.buildDirectory.dir("compose/binaries/main/app"))
    archiveFileName.set("FieldAudioAnalyzer-win-x64.zip")
    destinationDirectory.set(layout.buildDirectory.dir("dist"))
}

// 仅测试用：手机 ↔ 电脑互导实测。-PinteropArgs="export|<数据目录>|<包>" 或 "check|<包>|<NG 目录>|<工作目录>"
tasks.register<JavaExec>("interop") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.fieldaudio.analyzer.desktop.interop.InteropKt")
    args((project.findProperty("interopArgs")?.toString() ?: "").split("|"))
}
