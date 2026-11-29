import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// Switchboard for Linux. Most of the code is shared with the Android app: the Sync
// task below copies app/src/main/java, minus the Android-only files, and the
// Linux versions of those live in src/main/kotlin under the same names.
plugins {
    kotlin("jvm") version "2.1.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0"
    id("org.jetbrains.compose") version "1.7.3"
}

group = "app.switchboard"
version = (findProperty("sbVersion") as String?) ?: "1.0.0"

kotlin {
    jvmToolchain(21)
}

/** Android-only files in the shared tree; the Linux app has its own versions. */
val androidOnly = listOf(
    "app/switchboard/SbApp.kt",
    "app/switchboard/MainActivity.kt",
    "app/switchboard/push/**",
    "app/switchboard/widget/**",
    "app/switchboard/platform/**",
    "app/switchboard/ui/MainLayout.kt",
    "app/switchboard/ui/theme/PlatformTheme.kt",
    "app/switchboard/ui/chat/Html.kt",
    "app/switchboard/ui/chat/AudioPlayer.kt",
    "app/switchboard/ui/chat/MediaViewer.kt",
    "app/switchboard/ui/settings/NotificationSettings.kt",
    "org/**",
)

val syncShared by tasks.registering(Sync::class) {
    from("../app/src/main/java") { exclude(androidOnly) }
    into(layout.buildDirectory.dir("shared"))
}

// The Matrix SDK built for Linux: Kotlin bindings + libmatrix_sdk_ffi.so (see
// .github/workflows/switchboard-linux-sdk.yml). Unpacked into sdk/linux.
val sdkDir = file((findProperty("sdkDir") as String?) ?: "sdk/linux")

val versionFile by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version")
    val v = project.version.toString()
    inputs.property("version", v)
    outputs.dir(out)
    doLast { out.get().file("version.txt").asFile.apply { parentFile.mkdirs() }.writeText(v) }
}

// The native library goes next to the app (lib/app/resources), not inside a jar.
val appResources by tasks.registering(Sync::class) {
    from(sdkDir.resolve("native/linux-x86-64")) { include("*.so") }
    into(layout.buildDirectory.dir("appres/linux-x64"))
}

sourceSets {
    main {
        kotlin.srcDir(syncShared)
        kotlin.srcDir(sdkDir.resolve("kotlin"))
        resources.srcDir(versionFile)
    }
}

tasks.named("compileKotlin") { dependsOn(syncShared) }
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(appResources) }

dependencies {
    implementation(compose.desktop.linux_x64)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("sh.calvin.reorderable:reorderable:2.4.3")
    implementation("net.java.dev.jna:jna:5.18.1")
    implementation("org.json:json:20240303")
    implementation("org.jsoup:jsoup:1.18.3")
}

compose.desktop {
    application {
        mainClass = "app.switchboard.MainKt"
        jvmArgs += listOf("-Xss4m", "-XX:+UseZGC", "-Dawt.useSystemAAFontSettings=on", "-Dsun.java2d.uiScale.enabled=true")
        nativeDistributions {
            appResourcesRootDir.set(layout.buildDirectory.dir("appres"))
            targetFormats(TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "switchboard"
            packageVersion = project.version.toString()
            description = "Matrix client for everything you bridge into one place"
            vendor = "Switchboard"
            includeAllModules = true
            linux {
                iconFile.set(project.file("packaging/switchboard.png"))
                appCategory = "Network"
                shortcut = true
            }
        }
        buildTypes.release.proguard { isEnabled.set(false) }
    }
}

// `gradle run` from source: load the SDK library from sdk/linux.
afterEvaluate {
    tasks.withType<JavaExec>().configureEach {
        systemProperty("switchboard.libdir", sdkDir.resolve("native/linux-x86-64").absolutePath)
    }
}
