plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

android {
    namespace = "com.friday.videostudio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.friday.videostudio"
        minSdk = 26
        targetSdk = 35
        versionCode = 18
        versionName = "0.9.9"
    }

    // Release signing is enabled only in CI when the private signing secrets
    // are supplied. Debug builds continue to work without signing secrets.
    val releaseStorePath = System.getenv("FRIDAY_KEYSTORE_PATH")
    val releaseStorePassword = System.getenv("FRIDAY_KEYSTORE_PASSWORD")
    val releaseKeyAlias = System.getenv("FRIDAY_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("FRIDAY_KEY_PASSWORD") ?: releaseStorePassword
    if (!releaseStorePath.isNullOrBlank() &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStorePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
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
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
}
