plugins {
    kotlin("jvm") version "2.4.21"
    application
}

kotlin { jvmToolchain(17) }
sourceSets.main {
    kotlin.srcDirs("../app/src/main/java", "../desktop/src/main/kotlin")
    val root = "com/fieldaudio/analyzer/"
    for (pkg in listOf("audio", "compare", "dsp", "edit", "library", "project", "training"))
        kotlin.include(root + pkg + "/**")
    kotlin.include(root + "desktop/WavInput.kt", root + "desktop/Analyzer.kt")
    kotlin.exclude("**/audio/Decoder.kt")
}
sourceSets.test {
    kotlin.srcDir("../desktop/src/test/kotlin")
    kotlin.include("com/fieldaudio/analyzer/training/**", "**/TestWav.kt", "**/Signals.kt")
}
dependencies {
    implementation("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    testImplementation("junit:junit:4.13.2")
}
application { mainClass.set("com.fieldaudio.analyzer.training.ServerKt") }
distributions.main { contents { from("README.md") } }
