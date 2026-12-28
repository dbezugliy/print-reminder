import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing comes from ~/.printreminder/signing.properties on this PC, or from
// environment variables in GitHub Actions. The key itself never lives in the repository.
val signing = Properties().apply {
    val f = File(System.getProperty("user.home"), ".printreminder/signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secret(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() } ?: signing.getProperty(name)

android {
    namespace = "com.printreminder.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.printreminder.app"
        minSdk = 31
        targetSdk = 36
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.0.0-local"
        manifestPlaceholders["label"] = "Print Reminder"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (secret("KEYSTORE_FILE") != null) create("release") {
            storeFile = file(secret("KEYSTORE_FILE")!!)
            storePassword = secret("KEYSTORE_PASSWORD")
            keyAlias = "printreminder"
            keyPassword = secret("KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        // Separate id, so a test build never collides with the installed release.
        debug { applicationIdSuffix = ".debug"; manifestPlaceholders["label"] = "Print Reminder (test)" }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        // The release as users get it, but installable next to it without the signing key. Debug builds feel slow.
        create("trial") {
            initWith(getByName("release"))
            applicationIdSuffix = ".debug"
            manifestPlaceholders["label"] = "Print Reminder (test)"
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    // Sign-in for Google Tasks, which Android has no local copy of.
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
}
