plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ayan.canvasgrab"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.ayan.canvasgrab"
        minSdk = 29
        targetSdk = 34
        versionCode = 10
        versionName = "1.2.1"
    }

    // 签名文件不进版本库（见根 .gitignore 的 *.jks）。
    // 本地有 keystore 就用它签，没有就出未签名包，别人 clone 下来不会因为缺文件而构建失败。
    // 口令优先读环境变量，没设才用仓库自带那张自签证书的默认值。
    val keystoreFile = rootProject.file("keystore/canvasgrab-release.jks")
    val hasKeystore = keystoreFile.exists()

    signingConfigs {
        create("release") {
            if (hasKeystore) {
                storeFile = keystoreFile
                storePassword = System.getenv("CANVASGRAB_STORE_PASSWORD") ?: "doubao2024"
                keyAlias = System.getenv("CANVASGRAB_KEY_ALIAS") ?: "canvasgrab"
                keyPassword = System.getenv("CANVASGRAB_KEY_PASSWORD")
                    ?: System.getenv("CANVASGRAB_STORE_PASSWORD")
                    ?: "doubao2024"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasKeystore) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources.excludes.addAll(setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES"))
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
