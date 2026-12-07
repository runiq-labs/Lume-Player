plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Cada montagem no GitHub vira uma versão nova: 1.0.<número da montagem>
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
val tmdbKey = System.getenv("TMDB_KEY") ?: ""

android {
    namespace = "com.runiqlabs.lume"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.runiqlabs.lume"
        minSdk = 23
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        buildConfigField("String", "TMDB_KEY", "\"$tmdbKey\"")
        buildConfigField("String", "UPDATE_REPO", "\"runiq-labs/Lume-Player\"")
    }

    // Assinatura fixa (guardada nos segredos do GitHub, nunca no código):
    // toda versão nova consegue atualizar a anterior.
    val keyFile = file("lume.keystore")
    val keyPass = System.getenv("LUME_KEY_PASS") ?: ""
    signingConfigs {
        create("lume") {
            storeFile = keyFile
            storePassword = keyPass
            keyAlias = "lume"
            keyPassword = keyPass
        }
    }

    buildTypes {
        release {
            // Código otimizado: app mais leve e rolagem mais lisa no Mi Box
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keyFile.exists()) signingConfig = signingConfigs.getByName("lume")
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
        buildConfig = true
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.02")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")

    val media3 = "1.4.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("androidx.media3:media3-ui:$media3")

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
