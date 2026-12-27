plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.aibrowser.app"
    compileSdk = 34

    defaultConfig {
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        applicationId = "com.aibrowser.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 26000684
        versionName = "26.0.6.83"
        vectorDrawables.useSupportLibrary = true
        resourceConfigurations += listOf("zh", "en")
    }

    signingConfigs {
        create("shared") {
            storeFile = file("shared.keystore")
            storePassword = "aibrowser"
            keyAlias = "aibrowser"
            keyPassword = "aibrowser"
        }
    }

    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
            applicationId = "com.aibrowser.app"
            buildConfigField("String", "EDITION", "\"standard\"")
        }
        create("touchfish") {
            dimension = "edition"
            applicationId = "com.touchfish.ai"
            buildConfigField("String", "EDITION", "\"touchfish\"")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isDebuggable = true
            // Debug builds stay installable side-by-side with a release build.
            applicationIdSuffix = ".debug"
            versionNameSuffix = ""
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Self-signed so the produced APK is directly installable (no Play upload here).
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=kotlin.RequiresOptIn")
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/*.kotlin_module",
                "kotlin/**",
                "DebugProbesKt.bin"
            )
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    androidResources {
        noCompress += listOf("bin")
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.activity:activity-ktx:1.8.0")
    implementation("androidx.fragment:fragment-ktx:1.5.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.4")
    implementation("androidx.documentfile:documentfile:1.0.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")

    // 本地 YOLOv8n 物体识别（assets/vision/model.tflite）
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
}


// 每次构建完，自动把两个 flavor 的安装包复制到 dist/latest（文件名固定）
tasks.register("syncLatest") {
    doLast {
        val root = rootProject.projectDir
        val out = File(root, "dist/latest")
        out.mkdirs()
        val std = File(project.buildDir, "outputs/apk/standard/release/app-standard-release.apk")
        val tf = File(project.buildDir, "outputs/apk/touchfish/release/app-touchfish-release.apk")
        if (std.exists()) std.copyTo(File(out, "standard-latest.apk"), overwrite = true)
        if (tf.exists()) tf.copyTo(File(out, "touchfish-latest.apk"), overwrite = true)
    }
}
tasks.matching { it.name == "assembleStandardRelease" || it.name == "assembleTouchfishRelease" }
    .configureEach { finalizedBy("syncLatest") }
