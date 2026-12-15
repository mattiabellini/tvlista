plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "it.mattia.tvlista"
    compileSdk = 34

    defaultConfig {
        applicationId = "it.mattia.tvlista"
        minSdk = 21
        targetSdk = 34
        versionCode = 17
        versionName = "5.2"
    }

    // La firma usa la chiave locale se TVLISTA_KEYDIR punta alla cartella che la contiene.
    val keyDir = System.getenv("TVLISTA_KEYDIR")?.let { File(it) }
    if (keyDir != null && File(keyDir, "tvlista-release.jks").exists()) {
        signingConfigs {
            create("rel") {
                val pw = File(keyDir, "tvlista-release.txt").readLines().first { it.startsWith("storepass=") }.substringAfter("=")
                storeFile = File(keyDir, "tvlista-release.jks")
                storePassword = pw
                keyAlias = "tvlista"
                keyPassword = pw
            }
        }
        buildTypes {
            getByName("release") {
                signingConfig = signingConfigs.getByName("rel")
                isMinifyEnabled = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-datasource:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.core:core:1.12.0")
    implementation("io.coil-kt:coil:2.6.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}







