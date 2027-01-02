plugins {
    id("com.android.application")
}

val buildVersionCode = project.findProperty("versionCode")?.toString()?.toIntOrNull() ?: 200
val buildVersionName = project.findProperty("versionName")?.toString() ?: "2.0"

android {
    namespace = "io.github.camexifspoofer"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.camexifspoofer"
        minSdk = 29
        targetSdk = 36
        versionCode = buildVersionCode
        versionName = buildVersionName

        val officialSha256 = System.getenv("OFFICIAL_SIGNING_SHA256")
            ?.replace(":", "")
            ?.replace(Regex("\\s+"), "")
            ?.uppercase()
            .orEmpty()
        buildConfigField("String", "OFFICIAL_SIGNING_SHA256", "\"$officialSha256\"")
        buildConfigField("String", "OFFICIAL_REPO_URL", "\"https://github.com/vuong2401/Hook_cam_ximi\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        val ksPath = System.getenv("KEYSTORE_PATH")
        if (!ksPath.isNullOrBlank() && file(ksPath).exists()) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("io.github.libxposed:service:102.0.0")
    implementation("org.luckypray:dexkit:2.2.0")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")

    testImplementation("junit:junit:4.13.2")
}
