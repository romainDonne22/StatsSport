plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("dev.chaquopy")
}

android {
    namespace = "fr.statsport.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "fr.statsport.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
}

// Cœur Python embarqué : l'interpréteur CPython + numpy/pandas sont intégrés
// dans l'APK. Le package `sportdata` est copié dans src/main/python/ par
// sync_python.ps1 (ou `cp -r ../sportdata app/src/main/python/`).
chaquopy {
    version = "3.11"
    // Clé de licence Chaquopy si requise par votre licence (voir chaquopy.com) :
    // license = "XXXX-XXXX-XXXX-XXXX"
    pip {
        package("numpy>=1.26")
        package("pandas>=2.1")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.05.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
