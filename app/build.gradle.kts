import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.zarni.sskeyboard"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.zarni.sskeyboard"
        minSdk = 26
        targetSdk = 35
        versionCode = 28
        versionName = "0.28"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val lp = Properties().apply { rootProject.file("local.properties").inputStream().use { load(it) } }
        val key = if (project.hasProperty("noKey")) "" else lp.getProperty("gemini.key", "")
        buildConfigField("String", "GEMINI_KEY", "\"$key\"")
    }
    buildFeatures { buildConfig = true }
    val lpSign = Properties().apply { rootProject.file("local.properties").inputStream().use { load(it) } }
    lpSign.getProperty("release.keystore")?.let { ks ->
        signingConfigs.create("rel") {
            storeFile = file(ks); storePassword = lpSign.getProperty("release.password"); keyAlias = "ss"; keyPassword = lpSign.getProperty("release.password")
        }
    }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.findByName("rel") ?: signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isIncludeAndroidResources = true }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
}
