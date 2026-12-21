plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val repoRoot = rootProject.projectDir.parentFile
val nativeSoFile = File(repoRoot, "target/aarch64-linux-android/release/libshanjie_android.so")
val packedDataDir = File(rootProject.projectDir, "dist/data")
val skipBundleData = providers.gradleProperty("skipBundleData").map { it.toBoolean() }.getOrElse(false)

val stageJniLibs = tasks.register<Sync>("stageShanjieJniLibs") {
    into(layout.buildDirectory.dir("generated/shanjieJniLibs/arm64-v8a"))
    if (nativeSoFile.isFile) {
        from(nativeSoFile)
    }
}

val stageBundleAssets = tasks.register<Sync>("stageShanjieBundleAssets") {
    into(layout.buildDirectory.dir("generated/shanjieAssets/shanjie-data"))
    if (!skipBundleData && packedDataDir.isDirectory) {
        from(packedDataDir) {
            // Never bundle proprietary/user-supplied .cin tables into APK assets.
            exclude("liu/**", "**/*.cin")
        }
    }
}

android {
    namespace = "com.shanjie.ime"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.atistw.wujie.ime"
        minSdk = 26
        targetSdk = 35
        versionCode = 10101
        versionName = "1.1.1"
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets["main"].java.srcDirs("../jni-bridge/kotlin")
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("generated/shanjieJniLibs"))
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/shanjieAssets"))

    androidResources {
        noCompress += listOf("sjlx", "sjea", "sjpi", "sjlm", "sjtlm", "bin", "tsv", "txt")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

tasks.named("preBuild") {
    dependsOn(stageJniLibs, stageBundleAssets)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
