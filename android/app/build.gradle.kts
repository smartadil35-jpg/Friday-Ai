plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

android {
    namespace = "com.friday.videostudio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.friday.videostudio.v2"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "0.9.2"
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
}
