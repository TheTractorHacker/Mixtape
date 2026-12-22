import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.compose")
}

/*
 * Mixtape for Windows, macOS and Linux. It compiles the parts of :core
 * that are plain Kotlin as they are: the YouTube Music client and parser,
 * the song models, the HTTP client, settings, lyrics and Subsonic.
 * The few Android classes those touch (Context, SharedPreferences, Log)
 * have desktop stand-ins in src/shim. Everything else, the player
 * included, is its own. Of the phone's lossless code it takes only the
 * add-on protocol; JioSaavn, the add-on catalog and FLAC playback are its own.
 */
val appBuild = rootProject.file("app/build.gradle.kts").readText()
val appVersionName = Regex("""versionName = "([^"]+)"""").find(appBuild)!!.groupValues[1]
val appVersionCode = Regex("""versionCode = (\d+)""").find(appBuild)!!.groupValues[1]

val coreSources = rootProject.file("core/src/main/java")
val sharedFromCore = listOf(
    "com/opentune/data/model/**",
    "com/opentune/data/Http.kt",
    "com/opentune/data/DebugLog.kt",
    "com/opentune/data/AppLog.kt",
    // The Music Assistant client and the player that plays its audio (Sendspin), shared with the phone.
    "com/opentune/data/ma/MusicAssistant.kt",
    "com/opentune/data/ma/SignInProblem.kt",
    "com/opentune/data/ma/SearchSpell.kt",
    "com/opentune/data/ma/MaPlayback.kt",
    "com/opentune/data/ma/Sendspin.kt",
    // The tuning chat and the new-music radio it steers.
    "com/opentune/data/ma/MaDiscover.kt",
    "com/opentune/data/reco/DiscoveryTaste.kt",
    "com/opentune/data/reco/TunePicks.kt",
)

/*
 * The phone's own interface pieces, compiled as they are so the desktop looks
 * and moves the same: the dock and its lens, the side rail and the docked
 * player's frame, how pages and the player come and go, the player's buttons
 * and icons, and the press and focus effects. Glass, haptics and translated
 * labels, which reach into Android, have desktop stand-ins in src/shim.
 */
val appSources = rootProject.file("app/src/main/java")
val sharedFromApp = emptyList<String>()

/** core's BuildConfig, for the shared files that read it, with this build's version. */
val generateBuildConfig = tasks.register("generateBuildConfig") {
    val out = layout.buildDirectory.dir("generated/buildconfig")
    outputs.dir(out)
    inputs.property("version", appVersionName)
    // Mixtape's Last.fm application, as the phone builds take it (core/build.gradle.kts); empty
    // in a local build, where Settings asks for the listener's own key instead.
    val lastFmKey = providers.environmentVariable("LASTFM_API_KEY").orElse("").map { it.trim() }
    val lastFmSecret = providers.environmentVariable("LASTFM_API_SECRET").orElse("").map { it.trim() }
    inputs.property("lastFmKey", lastFmKey)
    inputs.property("lastFmSecret", lastFmSecret)
    // Mixtape's own Discord application (discord.com/developers, named "Mixtape"): Discord titles
    // the card with the application's name. Empty in a local build, where Settings takes one.
    val discordAppId = providers.environmentVariable("DISCORD_APP_ID").orElse("").map { it.trim() }
    inputs.property("discordAppId", discordAppId)
    doLast {
        require(discordAppId.get().isEmpty() || discordAppId.get().matches(Regex("[0-9]{17,20}"))) { "DISCORD_APP_ID must be a Discord application id" }
        listOf(lastFmKey.get(), lastFmSecret.get()).forEach {
            require(it.isEmpty() || it.matches(Regex("[a-fA-F0-9]{32}"))) { "Last.fm credentials must be 32 hex characters" }
        }
        val file = out.get().file("com/opentune/core/BuildConfig.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            |package com.opentune.core
            |
            |object BuildConfig {
            |    const val DEBUG = false
            |    const val VERSION_NAME = "$appVersionName"
            |    const val VERSION_CODE = $appVersionCode
            |    const val LASTFM_API_KEY = "${lastFmKey.get()}"
            |    const val LASTFM_API_SECRET = "${lastFmSecret.get()}"
            |    const val DISCORD_APP_ID = "${discordAppId.get()}"
            |}
            |""".trimMargin(),
        )
    }
}

sourceSets {
    main {
        kotlin {
            srcDir(coreSources)
            srcDir(appSources)
            srcDir(generateBuildConfig)
            include("com/opentune/desktop/mx/**", "com/opentune/core/**")
            include(sharedFromCore.filter { it.endsWith(".kt") || it.endsWith("**") })
            include(sharedFromApp)
        }
        java {
            srcDir(coreSources)
            srcDir("src/shim/java")
            include("android/**")
            include(sharedFromCore.filter { it.endsWith(".java") })
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")

    // The client the shared Music Assistant code talks through.
    implementation("io.ktor:ktor-client-core:3.5.2")
    implementation("io.ktor:ktor-client-okhttp:3.5.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.json:json:20240303")

    // Windows' own protection for the saved token (DPAPI), and the title bar and materials.
    implementation("net.java.dev.jna:jna:5.17.0")
    implementation("net.java.dev.jna:jna-platform:5.17.0")

    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")

    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    // The live check runs only when asked: -Dopentune.live=true
    systemProperty("opentune.live", System.getProperty("opentune.live") ?: "false")
    System.getProperty("opentune.video")?.let { systemProperty("opentune.video", it) }
    // Pictures of the window, drawn offscreen: -Dopentune.shots=/some/folder
    System.getProperty("mixtape.shots")?.let { systemProperty("mixtape.shots", it) }
    System.getProperty("mixtape.icons")?.let { systemProperty("mixtape.icons", it) }
    testLogging { showStandardStreams = true }
}

compose.desktop {
    application {
        mainClass = "com.opentune.desktop.mx.MainKt"
        nativeDistributions {
            // What each system's own installer tools make; the AppImage and the portable zip are wrapped
            // around createDistributable's app image by CI (see packaging/appimage.sh).
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Dmg, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "Mixtape"
            // Installers need MAJOR.MINOR.BUILD with MAJOR above 0. From 1.0.0 on that is the app's own version. Windows only upgrades over a LOWER number, and the pre-1.0 builds were 1.0.<versionCode> (up to 1.0.810), so the app must stay at 1.1.0 or higher.
            packageVersion = if (appVersionName.substringBefore('.').toInt() >= 1) appVersionName else "1.0.$appVersionCode"
            description = "A music player for your Music Assistant server"
            vendor = "Mixtape"
            // What jlink's scan suggests, plus java.naming (OkHttp's certificate check) and EC ciphers for HTTPS.
            modules("java.instrument", "jdk.unsupported", "java.naming", "jdk.crypto.ec", "java.net.http")
            macOS {
                iconFile.set(project.file("packaging/icons/AppIcon.icns"))
                bundleID = "app.mixtape.desktop"
            }
            windows {
                iconFile.set(project.file("packaging/icons/AppIcon.ico"))
                menuGroup = "Mixtape"
                upgradeUuid = "6c1f6c2e-5a3b-4d34-9a51-0e9c1d8f2a71"
            }
            linux {
                iconFile.set(project.file("packaging/icons/AppIcon.png"))
                debMaintainer = "78946189+justshivv@users.noreply.github.com"
                rpmLicenseType = "GPL-3.0"
            }
        }
    }
}
