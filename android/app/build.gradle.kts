plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "hu.runnerapp"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "hu.runnerapp"
        minSdk = 28
        targetSdk = 37
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = rootDir.resolve("../shared/version.txt").readText().trim()
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    signingConfigs {
        val store = System.getenv("KEYSTORE_FILE")
        if (!store.isNullOrEmpty()) create("release") {
            storeFile = file(store)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS").orEmpty().ifEmpty { "runnerapp" }
            keyPassword = System.getenv("KEY_PASSWORD").orEmpty().ifEmpty { System.getenv("KEYSTORE_PASSWORD") }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    sourceSets["main"].assets.directories.add("../../shared/seed")
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("shared.dir", rootDir.resolve("../shared").absolutePath)
                it.systemProperty("shots.dir", System.getProperty("shots.dir") ?: layout.buildDirectory.dir("shots").get().asFile.absolutePath)
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("roborazzi.test.record", "true")
                it.maxHeapSize = "2g"
                it.maxParallelForks = (Runtime.getRuntime().availableProcessors() - 1).coerceAtLeast(1)
            }
        }
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        jniLibs.excludes += "lib/x86_64/libsherpa-onnx-jni.so" // emulátoron a rendszer hangja szól, így kisebb az APK
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.window.core)
    implementation(libs.work)
    implementation(libs.health.connect)
    implementation(libs.play.location)
    implementation(libs.code.scanner)
    implementation(libs.maplibre)
    implementation(libs.retrofit)
    implementation(libs.retrofit.serialization)
    implementation(libs.sherpa) { artifact { type = "aar" } }
    implementation(libs.commons.compress)
    debugImplementation(libs.compose.test.manifest)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.mockwebserver)
}
