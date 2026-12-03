plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "cc.tpys"

    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "cc.tpys"
        minSdk = 31
        targetSdk = 37
        versionCode = 74
        versionName = "2.4.10"

        // 自用，只编自己手机的架构
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        create("release") {
            // 与图片压缩 1.9 同一证密钥对，证书指纹一致，可覆盖安装
            // 密码 = 本项目开工时间戳 2026-11-17 02:32:46
            storeFile = rootProject.file("../keys/tuya.jks")
            storePassword = "20261117023246"
            keyAlias = "imagecompressor"
            keyPassword = "20261117023246"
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
            signingConfig = signingConfigs.getByName("release")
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
val ndkHome = System.getenv("ANDROID_NDK_HOME") ?: "/root/android-sdk/ndk/28.2.13676358"

val cargoBuild = tasks.register<Exec>("cargoBuild") {
    group = "build"
    description = "编译 Rust cdylib 到 jniLibs/arm64-v8a"
    workingDir = rootProject.file("rust")
    environment("ANDROID_NDK_HOME", ndkHome)
    environment("ANDROID_NDK_ROOT", ndkHome)
    commandLine(
        System.getenv("CARGO_BIN") ?: ((System.getenv("HOME") ?: "/root") + "/.cargo/bin/cargo"), "ndk",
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
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
