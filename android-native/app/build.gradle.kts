import java.io.File

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val rustEnabled: Boolean = findProperty("rustEnabled")?.toString()?.toBooleanStrictOrNull() ?: false
val uniffiOutDir = layout.buildDirectory.dir("generated/source/uniffi/main/java")
val rustJniLibsDir = layout.buildDirectory.dir("rustJniLibs")

android {
    namespace = "com.sakib.mymoviehouse"
    compileSdk = 35
    ndkVersion = "26.3.11579264"

    defaultConfig {
        applicationId = "com.sakib.mymoviehouse"
        minSdk = 26
        targetSdk = 34
        versionCode = findProperty("versionCode")?.toString()?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 2
        versionName = findProperty("versionName")?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "2.0.1"
        vectorDrawables { useSupportLibrary = true }
        resourceConfigurations += listOf("en", "bn")
        buildConfigField("boolean", "RUST_ENGINE_ENABLED", rustEnabled.toString())
    }

    sourceSets {
        getByName("main") {
            if (rustEnabled) {
                java.srcDirs("src/rustEnabled/java", uniffiOutDir)
                jniLibs.srcDirs(rustJniLibsDir)
            } else {
                java.srcDirs("src/rustDisabled/java")
            }
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    val releaseStoreFilePath = System.getenv("RELEASE_KEYSTORE_PATH")
        ?: findProperty("releaseStoreFile")?.toString()
    val releaseStorePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
        ?: findProperty("releaseStorePassword")?.toString()
    val releaseKeyAlias = System.getenv("RELEASE_KEY_ALIAS")
        ?: findProperty("releaseKeyAlias")?.toString()
    val releaseKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")
        ?: findProperty("releaseKeyPassword")?.toString()
    val hasReleaseSigning = !releaseStoreFilePath.isNullOrBlank() &&
        file(releaseStoreFilePath).isFile &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFilePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            pickFirsts += listOf("META-INF/nanohttpd/default-mimetypes.properties")
        }
        jniLibs {
            useLegacyPackaging = true
            // MPV's native core (libmpv) is large and must be extracted to
            // disk before dlopen; legacy packaging above already extracts,
            // this keeps every ABI's .so files from being compressed away.
            keepDebugSymbols += listOf("**/libmpv.so", "**/libplayer.so", "**/libmpv*.so")
            pickFirsts += listOf("**/libc++_shared.so")
        }
    }
}

if (rustEnabled) {
    val buildRustNdk by tasks.registering(Exec::class) {
        group = "rust"
        description = "Builds libmmh_downloader.so for arm64-v8a and armeabi-v7a via cargo-ndk"
        workingDir = file("../rust")
        val jniOut = rustJniLibsDir.get().asFile.absolutePath
        doFirst {
            file(jniOut).mkdirs()
            val ndkDir = sequenceOf(
                System.getenv("ANDROID_NDK_HOME"),
                System.getenv("NDK_HOME"),
                System.getenv("ANDROID_NDK_ROOT"),
                System.getenv("ANDROID_HOME")?.let { "$it/ndk/${android.ndkVersion}" },
                System.getenv("ANDROID_SDK_ROOT")?.let { "$it/ndk/${android.ndkVersion}" },
            ).filterNotNull().firstOrNull { file(it).isDirectory }
                ?: runCatching { android.ndkDirectory.absolutePath }.getOrNull()

            if (!ndkDir.isNullOrBlank()) {
                environment("ANDROID_NDK_HOME", ndkDir)
                environment("NDK_HOME", ndkDir)
                environment("ANDROID_NDK_ROOT", ndkDir)
            }
            val cargoBin = "${System.getProperty("user.home")}/.cargo/bin"
            val currentPath = System.getenv("PATH").orEmpty()
            val sepChar = File.pathSeparatorChar
            if (file(cargoBin).isDirectory && !currentPath.split(sepChar).contains(cargoBin)) {
                environment("PATH", "$cargoBin$sepChar$currentPath")
            }
        }
        commandLine(
            "cargo",
            "ndk",
            "-t", "arm64-v8a",
            "-t", "armeabi-v7a",
            "--platform", "26",
            "-o", jniOut,
            "build",
            "--release",
            "--package", "mmh-downloader",
        )
    }

    val generateUniffiBindings by tasks.registering(Exec::class) {
        group = "rust"
        description = "Generates Kotlin UniFFI bindings from libmmh_downloader.so"
        dependsOn(buildRustNdk)
        workingDir = file("../rust")
        val soPath = rustJniLibsDir.get().file("arm64-v8a/libmmh_downloader.so").asFile.absolutePath
        val outPath = uniffiOutDir.get().asFile.absolutePath
        doFirst {
            file(outPath).mkdirs()
            val cargoBin = "${System.getProperty("user.home")}/.cargo/bin"
            val currentPath = System.getenv("PATH").orEmpty()
            val sepChar = File.pathSeparatorChar
            if (file(cargoBin).isDirectory && !currentPath.split(sepChar).contains(cargoBin)) {
                environment("PATH", "$cargoBin$sepChar$currentPath")
            }
        }
        commandLine(
            "cargo",
            "run",
            "--package", "uniffi-bindgen",
            "--",
            "generate",
            "--library", soPath,
            "--language", "kotlin",
            "--out-dir", outPath,
            "--no-format",
        )
    }

    tasks.named("preBuild") {
        dependsOn(generateUniffiBindings)
    }
}

dependencies {
    if (rustEnabled) {
        implementation("net.java.dev.jna:jna:5.14.0@aar")
    }
    implementation("com.github.sfsakhawat999:mpvRex-libmpv:v0.1.0")

    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")

    // Jetpack Compose (MVVM UI)
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // ---- Networking, Local Proxy (NanoHTTPD), JSON & HTML Parsing (100% Standalone On-Device) ----
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("io.coil-kt:coil-compose:2.6.0")

    // ---- Local Playback Engine: MPV (mpvRex-libmpv, same native core as MPV-infinity) ----
    // (declared above via com.github.sfsakhawat999:mpvRex-libmpv)

    // ---- Room Database (Segmented Resumable Downloads) ----
    val roomVersion = "2.7.2"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // ---- Unit Testing ----
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-reflect:2.2.21")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
