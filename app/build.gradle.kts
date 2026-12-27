import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.newseditor.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.newseditor.app"
        minSdk = 29
        targetSdk = 35
        // প্রতি বিল্ডে বাড়ে, তাই নতুন APK পুরনোর ওপর আপডেট হয়ে বসে (সেটিংস, প্রিসেট থাকে)
        versionCode = (System.currentTimeMillis() / 60000L).toInt()
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // সবসময় একই সাইনিং কী, নাহলে প্রতিবার নতুন APK ইনস্টলে আগেরটা মুছতে হয়
    signingConfigs {
        create("fixed") {
            storeFile = file("news-editor.keystore")
            storePassword = "newseditor123"
            keyAlias = "newseditor"
            keyPassword = "newseditor123"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("fixed") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("com.google.guava:guava:33.3.1-android")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    // Kiki v2 অফলাইন ভয়েসের জন্য sherpa-onnx (GitHub Actions বিল্ডের সময় app/libs এ নামানো হয়)
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
}

// sherpa-onnx লাইব্রেরি (Kiki ভয়েস) না থাকলে বিল্ডের সময় নিজে নামিয়ে নেয়
val sherpaAar = file("libs/sherpa-onnx-2.0.4.aar")
val downloadSherpa by tasks.registering {
    outputs.file(sherpaAar)
    doLast {
        if (!sherpaAar.exists() || sherpaAar.length() < 1_000_000L) {
            sherpaAar.parentFile.mkdirs()
            val tmp = File(sherpaAar.path + ".part")
            URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar")
                .toURL().openStream().use { ins -> tmp.outputStream().use { os -> ins.copyTo(os) } }
            sherpaAar.delete()
            tmp.renameTo(sherpaAar)
        }
    }
}
tasks.named("preBuild") { dependsOn(downloadSherpa) }
tasks.matching { it.name.endsWith("AarMetadata") }.configureEach { dependsOn(downloadSherpa) }
