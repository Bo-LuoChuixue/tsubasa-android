import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tsubasa.mobile"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tsubasa.mobile"
        minSdk = 26
        targetSdk = 34
        versionCode = (project.findProperty("appVersionCode") as String?)?.toInt() ?: 10001
        versionName = (project.findProperty("appVersionName") as String?) ?: "1.0.1"
        resourceConfigurations += listOf("zh", "en")
    }

    signingConfigs {
        create("release") {
            // The keystore is stored as base64 text so it survives API-based
            // pushes and git transfers intact; decoded into build/ at configure time.
            val b64 = rootProject.file("keystore/tsubasa-release.jks.b64")
            val decoded = rootProject.layout.buildDirectory.file("tsubasa-release.jks").get().asFile
            if (b64.exists()) {
                decoded.parentFile.mkdirs()
                decoded.writeBytes(Base64.getDecoder().decode(b64.readText().trim()))
            }
            storeFile = if (decoded.exists()) decoded else rootProject.file("keystore/tsubasa-release.jks")
            storePassword = System.getenv("TSUBASA_STORE_PASSWORD") ?: "tsubasa2026"
            keyAlias = System.getenv("TSUBASA_KEY_ALIAS") ?: "tsubasa"
            keyPassword = System.getenv("TSUBASA_KEY_PASSWORD") ?: "tsubasa2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            // Same key as release, so a debug build installs over a release
            // build (and vice versa) without a signature mismatch.
            signingConfig = signingConfigs.getByName("release")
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
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf("META-INF/**", "kotlin/**")
        }
    }
}

dependencies {
    // Built from tsubasa-src/mobile by gomobile bind (see scripts/build-engine.sh).
    implementation(files("libs/tsubasa.aar"))
}
