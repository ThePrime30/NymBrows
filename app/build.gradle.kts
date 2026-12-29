import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing comes from keystore.properties (repo root, or keystore/keystore.properties) or from the
// environment variables SIGNING_STORE_FILE, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS, SIGNING_KEY_PASSWORD.
// None of these are in the public repository: without them `assembleRelease` produces an unsigned APK and
// `assembleDebug` a debug-signed one.
val releaseSigning: Map<String, String>? = run {
    val props = Properties()
    listOf("keystore.properties", "keystore/keystore.properties").map { rootProject.file(it) }
        .firstOrNull { it.isFile }?.inputStream()?.use { props.load(it) }
    fun value(key: String, env: String): String? = (props.getProperty(key) ?: System.getenv(env))?.takeIf { it.isNotBlank() }
    val m = mapOf(
        "storeFile" to value("storeFile", "SIGNING_STORE_FILE"),
        "storePassword" to value("storePassword", "SIGNING_STORE_PASSWORD"),
        "keyAlias" to value("keyAlias", "SIGNING_KEY_ALIAS"),
        "keyPassword" to value("keyPassword", "SIGNING_KEY_PASSWORD"),
    )
    if (m.values.all { it != null } && rootProject.file(m["storeFile"]!!).isFile) m.mapValues { it.value!! } else null
}

android {
    namespace = "com.nymbrows.browser"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.nymbrows.browser"
        minSdk = 23
        targetSdk = 35
        versionCode = 12
        versionName = "1.5.3"
        vectorDrawables { useSupportLibrary = true }
        resourceConfigurations += listOf("en")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = rootProject.file(releaseSigning.getValue("storeFile"))
                storePassword = releaseSigning.getValue("storePassword")
                keyAlias = releaseSigning.getValue("keyAlias")
                keyPassword = releaseSigning.getValue("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSigning != null) signingConfig = signingConfigs.getByName("release")
        }
        debug { applicationIdSuffix = ".debug"; versionNameSuffix = "-debug" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint {
        abortOnError = true
        checkReleaseBuilds = true
        htmlReport = true
        textReport = true
        error += setOf("NewApi", "InlinedApi", "MissingPermission", "UnsafeOptInUsageError")
        // Dependency versions are pinned on purpose for this stable release (each was tested with the build).
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        // Compress native libs (ML Kit offline translator) to keep the APK small.
        jniLibs { useLegacyPackaging = true }
    }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("dev.chrisbanes.haze:haze:1.1.1")
    // Built-in video player
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    // v1.5.2: SurfaceView-based PlayerView (no media3 controller UI is used; the controls are our own Compose code)
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // v1.4: background playback, offline translation, secure DNS, data vault
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    implementation("androidx.biometric:biometric:1.1.0")
    // v1.5: Custom Tabs provider, baseline profile install
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
