plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.motionvault.app"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.motionvault.app"
        minSdk = 34
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0-m1"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-O3", "-march=armv8.2-a+fp16+dotprod", "-fexceptions", "-frtti")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                    "-DOpenCV_DIR=${System.getenv("OPENCV_ANDROID_SDK") ?: "${rootDir}/third_party/opencv-android/sdk/native/jni"}",
                    "-DEIGEN3_INCLUDE_DIR=${System.getenv("EIGEN3_INCLUDE_DIR") ?: "${rootDir}/third_party/eigen"}"
                )
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Always sign release APK (uses debug keystore unless a release keystore is configured)
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += listOf("META-INF/AL2.0", "META-INF/LGPL2.1")
        }
        jniLibs {
            // Required for 16 KB page-size alignment on Android 15+
            useLegacyPackaging = false
            pickFirsts += listOf("lib/arm64-v8a/libc++_shared.so")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Full FFmpegKit GPL with 16 KB page-size alignment (verified from Conversion Vault)
    implementation("io.github.jamaismagic.ffmpeg:ffmpeg-kit-main-full-gpl-16kb:6.1.4")

    // Native ONNX Runtime Android (16 KB page-size aligned)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
}
