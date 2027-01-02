plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "cc.tpys"

    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "cc.tpys"
        minSdk = 31
        targetSdk = 37
        versionCode = 89
        versionName = "2.7.0"

        // Personal build: only the ABI of this phone
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // 开源仓库不保存签名密钥。需要打 release 时通过环境变量提供：
    // TUYA_KEYSTORE / TUYA_STORE_PASSWORD / TUYA_KEY_ALIAS / TUYA_KEY_PASSWORD
    val releaseKeystore = System.getenv("TUYA_KEYSTORE")
    val releaseStorePassword = System.getenv("TUYA_STORE_PASSWORD")
    val releaseKeyAlias = System.getenv("TUYA_KEY_ALIAS") ?: "imagecompressor"
    val releaseKeyPassword = System.getenv("TUYA_KEY_PASSWORD") ?: releaseStorePassword
    val hasReleaseSigning = !releaseKeystore.isNullOrBlank() && !releaseStorePassword.isNullOrBlank()

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = rootProject.file(releaseKeystore!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
            enableV1Signing = false
            enableV2Signing = true
            enableV3Signing = true
            enableV4Signing = false
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

// Rust 侧：cargo-ndk 交叉编译，产物直接落 jniLibs
val ndkHome = System.getenv("ANDROID_NDK_HOME")
    ?: System.getenv("ANDROID_NDK_ROOT")
    ?: error("请设置 ANDROID_NDK_HOME 指向 Android NDK 目录")
val cargoBin = System.getenv("CARGO_BIN") ?: "cargo"

val cargoBuild = tasks.register<Exec>("cargoBuild") {
    group = "build"
    description = "编译 Rust cdylib 到 jniLibs/arm64-v8a"
    workingDir = rootProject.file("rust")
    environment("ANDROID_NDK_HOME", ndkHome)
    environment("ANDROID_NDK_ROOT", ndkHome)
    commandLine(
        cargoBin, "ndk",
        "-t", "arm64-v8a",
        "-o", "../app/src/main/jniLibs",
        "build", "--release"
    )
    inputs.dir(rootProject.file("rust/src"))
    inputs.file(rootProject.file("rust/Cargo.toml"))
    outputs.dir(rootProject.file("app/src/main/jniLibs"))
}

tasks.named("preBuild").configure {
    dependsOn(cargoBuild)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
}
