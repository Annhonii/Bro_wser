plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNum = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.annhonii.browser"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.annhonii.browser"
        minSdk = 21
        targetSdk = 34
        versionCode = buildNum
        versionName = "1.0.$buildNum"
    }
    // Real release key comes from CI secrets (see workflow). Falls back to the debug key
    // when the keystore isn't provided so local/forked builds still work.
    val ksFile = System.getenv("KEYSTORE_FILE")?.let { file(it) }
    signingConfigs {
        if (ksFile != null && ksFile.exists()) {
            create("release") {
                storeFile = ksFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}
