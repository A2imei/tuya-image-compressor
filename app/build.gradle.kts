import java.io.File
import java.security.MessageDigest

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

// Rust 侧：cargo-ndk 交叉编译，产物直接落 jniLibs。
// 仓库同时提交了预编译 libtuya_core.so 与源码哈希 stamp（rust/Cargo.lock 参与），
// 克隆后若 Rust 源码没变就跳过 cargo（省 3 分钟且不要求本机装 Rust/NDK）；
// 改了 rust/src、Cargo.toml 或 Cargo.lock 会哈希不匹配自动重编，并更新 stamp 供提交。
// 需要强制重编可加 -PforceRust。
val rustDir = rootProject.file("rust")
val rustJniDir = rootProject.file("app/src/main/jniLibs/arm64-v8a")
val rustSo = File(rustJniDir, "libtuya_core.so")
val rustStamp = File(rustJniDir, "libtuya_core.stamp")

fun rustSourcesHash(): String {
    val md = MessageDigest.getInstance("SHA-256")
    val files = ArrayList<File>()
    fun collect(f: File) {
        if (!f.exists()) return
        if (f.isDirectory) (f.listFiles() ?: emptyArray()).sortedBy { it.name }.forEach { collect(it) }
        else if (f.isFile) files.add(f)
    }
    listOf(File(rustDir, "src"), File(rustDir, "Cargo.toml"), File(rustDir, "Cargo.lock"))
        .forEach { collect(it) }
    files.sortedBy { it.relativeTo(rustDir).invariantSeparatorsPath }.forEach { f ->
        md.update(f.relativeTo(rustDir).invariantSeparatorsPath.toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(f.readBytes())
        md.update(0)
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

val rustHash = rustSourcesHash()
val forceRust = project.hasProperty("forceRust")

val cargoBuild = tasks.register<Exec>("cargoBuild") {
    group = "build"
    description = "编译 Rust cdylib 到 jniLibs/arm64-v8a（源码未变且已有预编译 so 时跳过）"
    workingDir = rustDir
    onlyIf {
        val prebuiltMatches = rustSo.isFile && rustStamp.isFile &&
            rustStamp.readText().trim() == rustHash
        if (prebuiltMatches && !forceRust) {
            logger.lifecycle("cargoBuild skipped: prebuilt libtuya_core.so matches rust sources ($rustHash)")
        }
        forceRust || !prebuiltMatches
    }
    doFirst {
        val ndk = System.getenv("ANDROID_NDK_HOME")
            ?: System.getenv("ANDROID_NDK_ROOT")
            ?: error("请设置 ANDROID_NDK_HOME 指向 Android NDK 目录")
        val cargo = System.getenv("CARGO_BIN") ?: "cargo"
        workingDir = rustDir
        environment("ANDROID_NDK_HOME", ndk)
        environment("ANDROID_NDK_ROOT", ndk)
        commandLine(
            cargo, "ndk",
            "-t", "arm64-v8a",
            "-o", "../app/src/main/jniLibs",
            "build", "--release"
        )
    }
    doLast {
        rustStamp.parentFile?.mkdirs()
        rustStamp.writeText(rustHash + "\n")
    }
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
