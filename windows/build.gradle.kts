import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.compose") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
    id("org.jetbrains.compose") version "1.13.0"
    id("com.gradleup.shadow") version "9.6.1"
}

group = "com.notifybridge"
version = "1.0.10"

// The Windows build is cross-built on a Mac. Compose's desktop artifacts carry
// the Skiko natives for every OS; `-Pnb.target=windows-x64` keeps only the
// Windows x64 ones in the fat jar (see shadowJar below).
val target = providers.gradleProperty("nb.target").orNull
require(target == null || target == "windows-x64") { "Unknown nb.target '$target'" }
val composeVersion = "1.13.0"
val ktor = "3.6.2"

dependencies {
    implementation("org.jetbrains.compose.runtime:runtime:$composeVersion")
    implementation("org.jetbrains.compose.ui:ui:$composeVersion")
    implementation("org.jetbrains.compose.foundation:foundation:$composeVersion")
    implementation("org.jetbrains.compose.material3:material3:$composeVersion")
    implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    implementation("io.ktor:ktor-server-core:$ktor")
    implementation("io.ktor:ktor-server-cio:$ktor")
    implementation("io.ktor:ktor-server-websockets:$ktor")
    implementation("org.slf4j:slf4j-simple:2.0.17")

    implementation("com.google.zxing:core:3.5.4")
    implementation("net.java.dev.jna:jna-platform:5.19.1")

    testImplementation(kotlin("test"))
    testImplementation("io.ktor:ktor-client-cio:$ktor")
    testImplementation("io.ktor:ktor-client-websockets:$ktor")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

kotlin {
    jvmToolchain(21)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
}

compose.desktop {
    application {
        mainClass = "com.notifybridge.windows.MainKt"
    }
}

// Development runs next to the real Mac app (which owns port 8765):
// `NB_PORT=18765 ./gradlew run` serves on another port.
tasks.withType<JavaExec>().configureEach {
    providers.environmentVariable("NB_PORT").orNull?.let { systemProperty("nb.port", it) }
    providers.environmentVariable("NB_INSTANCE_PORT").orNull?.let { systemProperty("nb.instancePort", it) }
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// material-icons-extended is about 90 MB of classes; keep only the icons the
// app imports. (scripts/build-windows.sh checks that every referenced icon is in the jar.)
val usedIcons: Set<String> = fileTree("src/main/kotlin").files.flatMap { file ->
    Regex("""import androidx\.compose\.material\.icons\.((?:automirrored\.)?[a-z]+)\.(\w+)""")
        .findAll(file.readText()).map { "${it.groupValues[1].replace('.', '/')}/${it.groupValues[2]}" }.toList()
}.toSet()
val iconClass = Regex("""androidx/compose/material/icons/((?:automirrored/)?[a-z]+)/(\w+?)Kt(\$.*)?\.class""")

// One self-contained jar: dist/…/app/NotifyBridge.jar.
tasks.shadowJar {
    // The excludes below depend on these, so they count as inputs.
    inputs.property("nbTarget", target ?: "current")
    inputs.property("usedIcons", usedIcons.sorted().joinToString(","))
    exclude { element ->
        val match = iconClass.matchEntire(element.path)
        match != null && "${match.groupValues[1]}/${match.groupValues[2]}" !in usedIcons
    }
    archiveFileName.set("NotifyBridge.jar")
    manifest {
        attributes(
            "Main-Class" to "com.notifybridge.windows.MainKt",
            "Implementation-Version" to project.version,
        )
    }
    mergeServiceFiles()
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/*.EC")
    if (target == "windows-x64") {
        // Skiko for other systems (about 90 MB) and JNA's other native libraries.
        exclude("libskiko-*", "skiko-windows-arm64.dll*")
        exclude { Regex("^com/sun/jna/(aix-|darwin|dragonflybsd-|freebsd-|linux-|openbsd-|sunos-|win32-x86/|win32-aarch64/).*").matches(it.path) }
    }
}
