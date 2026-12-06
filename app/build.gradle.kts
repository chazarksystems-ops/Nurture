plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// See gradle.properties: false builds the app with the stub mind and no native code.
val useLlama = (findProperty("nurture.useLlama") as String?)?.toBoolean() ?: true

android {
    namespace = "dev.nurture.pt1"
    compileSdk = 36

    defaultConfig {
        // Its own id, so this arm installs beside the LLM app from main instead of replacing it.
        applicationId = "dev.nurture.pt1.zero"
        minSdk = 31          // Android 12: thermal headroom API
        targetSdk = 36
        versionCode = 3
        versionName = "pt1-zero-0.1"

        if (useLlama) {
            ndk { abiFilters += listOf("arm64-v8a") }   // the S26 Ultra; emulators fall back to the stub mind
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DCMAKE_BUILD_TYPE=Release",
                        "-DANDROID_STL=c++_shared",
                        // 16 KB page alignment (not the default before NDK r28).
                        "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                    )
                }
            }
        }
    }

    if (useLlama) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

// Target Java 17 bytecode with whatever JDK runs Gradle (Android Studio's bundled one),
// instead of requiring a separate JDK 17 install.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":zero"))
    implementation(libs.kotlinx.coroutines.android)
}
