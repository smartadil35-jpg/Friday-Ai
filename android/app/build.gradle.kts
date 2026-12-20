import java.io.File
import java.net.URL
import java.util.zip.ZipFile

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

android {
    namespace = "com.friday.videostudio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.friday.videostudio"
        minSdk = 26
        targetSdk = 35
        versionCode = 41
        versionName = "0.9.32"
    }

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
            signingConfig?.enableV1Signing = true
            signingConfig?.enableV2Signing = true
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


val voskAssetsDir = layout.buildDirectory.dir("generated/voskAssets/main")
val prepareVoskHindiModel by tasks.registering {
    val outputDir = voskAssetsDir
    outputs.dir(outputDir)
    doLast {
        val root = outputDir.get().asFile
        val modelDir = File(root, "model-hi")
        val uuidFile = File(modelDir, "uuid")
        if (!uuidFile.exists()) {
            root.deleteRecursively()
            modelDir.mkdirs()
            val archive = File(layout.buildDirectory.get().asFile, "vosk-model-small-hi-0.22.zip")
            archive.parentFile.mkdirs()
            if (!archive.exists() || archive.length() < 10_000_000L) {
                URL("https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip").openConnection().apply {
                    connectTimeout = 30000
                    readTimeout = 120000
                }.getInputStream().use { input ->
                    archive.outputStream().use { output -> input.copyTo(output) }
                }
            }
            ZipFile(archive).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val parts = entry.name.split("/")
                    if (parts.size < 2) continue
                    val relative = parts.drop(1).joinToString("/")
                    if (relative.isBlank()) continue
                    val target = File(modelDir, relative)
                    if (entry.isDirectory) target.mkdirs()
                    else {
                        target.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                    }
                }
            }
            uuidFile.writeText("friday-vosk-hi-0.22")
        }
    }
}

android.sourceSets.getByName("main").assets.srcDir(voskAssetsDir)
tasks.named("preBuild").configure { dependsOn(prepareVoskHindiModel) }

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    // Vosk 0.3.45 declares legacy JNA 4.4.0 as a transitive JAR. Use the Android AAR
    // explicitly so JNA packages android-aarch64/libjnidispatch.so in the APK.
    implementation("net.java.dev.jna:jna:5.17.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.45") {
        exclude(group = "net.java.dev.jna", module = "jna")
    }
}
