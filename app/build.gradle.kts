plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.avsync"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.avsync"
        minSdk = 24
        targetSdk = 34
        versionCode = 2
        versionName = "1.1"
        // نسيب العربي والإنجليزي بس (يقلل موارد المكتبات)
        resourceConfigurations += listOf("ar", "en")
    }

    // أكبر سبب لحجم التطبيق الكبير: المحرك (Python + FFmpeg) متكرر لكل أنواع المعالجات.
    // هنا بنطلع APK منفصل لكل نوع، وكل واحد فيهم أصغر بكتير.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")

    // محرك استخراج وتنزيل محلي داخل الهاتف (yt-dlp + Python + FFmpeg)
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}
