import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

val hasExtension = file("privat.gradle.kts").exists()

android {
    namespace = "io.github.veritasx1.lidio"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.veritasx1.lidio"
        minSdk = 29
        targetSdk = 35
        versionCode = 206
        versionName = "0.4.151"
    }

    // "oeffentlich" is LiDio as published. A further variant exists only where its own build file is present (privat.gradle.kts).
    flavorDimensions += "variante"
    productFlavors {
        create("oeffentlich") {
            dimension = "variante"
        }
        if (hasExtension) create("privat") {
            dimension = "variante"
            applicationIdSuffix = ".privat"
            versionNameSuffix = "-privat"
            ndk { abiFilters += listOf("arm64-v8a") }
            proguardFile("proguard-privat.pro")
        }
    }

    signingConfigs {
        create("release") {
            if (keystoreProperties.isNotEmpty()) {
                storeFile = rootProject.file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
            }
        }
    }

    buildTypes {
        release {
            signingConfig = if (keystoreProperties.isNotEmpty()) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (project.hasProperty("probe")) applicationIdSuffix = ".probe"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            // Card aaafe677: run together in one JVM, Compose never got idle in StatusBarTest/WinampModeTest (each green alone and in
            // every pair) – what one class leaves running disturbs a later one. Each class in its own JVM: the full run works.
            it.setForkEvery(1)
            it.maxParallelForks = 2
            // Tests check the German texts (the source language) – regardless of the computer's locale.
            it.systemProperty("lidio.language", (project.findProperty("lang") as String?) ?: "de")
            // Pictures: ./gradlew testDebugUnitTest -Pshots=/folder
            (project.findProperty("shots") as String?)?.let { folder -> it.systemProperty("lidio.shots", folder) }
        }
    }

    packaging {
        resources.excludes.add("/META-INF/{AL2.0,LGPL2.1}")
        // Native programs are unpacked from these .so files at runtime – they must stay as files.
        jniLibs.useLegacyPackaging = true
    }
}

// The translations: one catalogue for both apps, kept with the Ubuntu app.
val copyLocale by tasks.registering(Sync::class) {
    from(rootProject.file("../linux/lidio/locale")) { include("*.json") }
    into(layout.buildDirectory.dir("generated/locale/locale"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/locale"))
// Rechtliches (card 93f6a101): the licence list, built by tools/lizenzen.py, shared with the Ubuntu app.
val copyLicenses by tasks.registering(Sync::class) {
    from(rootProject.file("../shared/lizenzen")) { include("lizenzen.json") }
    // Milkdrop presets on request (card 93611f35): only the list of what to fetch and check – no presets in the app.
    from(rootProject.file("../shared/milkdrop")) { include("auswahl.json"); rename { "milkdrop-auswahl.json" } }
    into(layout.buildDirectory.dir("generated/lizenzen"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/lizenzen"))
// Liquid Glass like the home screen (Olaf 11.11.): the Li apps' shared materials as a source folder (~/LiMaterial/README.md).
android.sourceSets["main"].java.srcDirs(rootProject.file("../../LiMaterial/kern/src"), rootProject.file("../../LiMaterial/compose/src"))
tasks.named("preBuild") { dependsOn(copyLocale, copyLicenses) }

dependencies {
    // AndroidX and Media3 only – no analytics, ads or tracking. The network goes to the user's own server.
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation("androidx.core:core-ktx:1.13.1")
    // Card 3ea010a2: audio CDs over USB – the core shared with LiBurn
    implementation(project(":liburn-kern"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation(composeBom)
    // Michelle 12.11. (b957ca48): right after installing, LiDio ran interpreted and JIT-compiled while one used it (597 ms in the
    // search trace) – with ProfileInstaller the phone compiles LiDio's code (src/main/baseline-prof.txt) and Compose's ahead.
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    // "Modern" look (card d894cc42): the frosted glass of iOS 26 – real background blur (Apache-2.0).
    implementation("dev.chrisbanes.haze:haze:1.5.4")
    val media3 = "1.9.0"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-datasource:$media3")
    implementation("androidx.media3:media3-database:$media3")
    // Card af556d77: radio stations that send HLS (.m3u8) – BBC, Deutschlandradio and others.
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    // FFmpeg decoders (Jellyfin's build, GPL-3.0): AC3/E-AC3, DTS, TrueHD, ALAC, FLAC … when the phone lacks them.
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.32.2")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.32.2")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

if (hasExtension) apply(from = "privat.gradle.kts")

// Kotlin builds for the same Java as above, whatever JDK Gradle runs on (the M1 has only JDK 21 – without this the build stops
// with "Inconsistent JVM-target compatibility").
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
