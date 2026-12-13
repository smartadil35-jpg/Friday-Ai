import java.util.Base64
import java.security.MessageDigest

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

android {
    namespace = "com.friday.videostudio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.friday.videostudio"
        minSdk = 26
        targetSdk = 35
        versionCode = 21
        versionName = "1.1.0"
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


/*
 * Rebuild the exact user-provided FRIDAY circular logo from small text chunks.
 * This avoids binary-upload truncation in repository tooling while keeping
 * the resulting APK resource as the original WebP artwork.
 */
val assembleFridayLogoAsset = tasks.register("assembleFridayLogoAsset") {
    val partsDirectory = file("src/main/friday-brand-assets/logo")
    val outputLogo = file("src/main/res/drawable-nodpi/friday_neural_logo.webp")
    inputs.dir(partsDirectory)
    outputs.file(outputLogo)
    doLast {
        val parts = partsDirectory.listFiles()
            ?.filter { it.name.matches(Regex("part-\\d+\\.b64")) }
            ?.sortedBy { it.name }
            ?: error("FRIDAY logo source parts are missing.")
        require(parts.size == 4) { "Expected 4 FRIDAY logo parts; found ${parts.size}." }
        val encoded = parts.joinToString(separator = "") { it.readText().trim() }
        val bytes = Base64.getDecoder().decode(encoded)
        require(bytes.size == 6192) { "FRIDAY logo asset size mismatch: ${bytes.size} bytes." }
        outputLogo.parentFile.mkdirs()
        outputLogo.writeBytes(bytes)
    }
}
val assembleFridayReferenceHero = tasks.register("assembleFridayReferenceHero") {
    val partsDirectory = file("src/main/friday-brand-assets/hero")
    val outputHero = file("src/main/res/drawable-nodpi/friday_reference_hero.webp")
    inputs.dir(partsDirectory)
    outputs.file(outputHero)
    doLast {
        val parts = partsDirectory.listFiles()
            ?.filter { it.name.matches(Regex("part-\\d+\\.b64")) }
            ?.sortedBy { it.name }
            ?: error("FRIDAY reference hero source parts are missing.")
        require(parts.size == 9) { "Expected 9 FRIDAY hero parts; found ${parts.size}." }
        val encoded = parts.joinToString(separator = "") { it.readText().trim() }
        require(encoded.length == 51512) { "FRIDAY hero base64 length mismatch: ${encoded.length}." }
        val bytes = Base64.getDecoder().decode(encoded)
        require(bytes.size == 38632) { "FRIDAY hero asset size mismatch: ${bytes.size} bytes." }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        require(digest == "3a4e23e10a65d4a5e7851754ea396efea13573528a7474cad7ab91289c4b4e3d") {
            "FRIDAY hero image checksum mismatch: $digest"
        }
        outputHero.parentFile.mkdirs()
        outputHero.writeBytes(bytes)
    }
}
tasks.named("preBuild").configure {
    dependsOn(assembleFridayLogoAsset, assembleFridayReferenceHero)
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
}
