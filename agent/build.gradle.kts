plugins {
    id("com.android.application")
}

android {
    namespace = "org.dualremote.agent"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    sourceSets.getByName("main").kotlin.directories += rootProject.file("bridge/src/main/java").absolutePath
    buildFeatures { aidl = true }

    defaultConfig {
        applicationId = "org.dualremote.agent"
        minSdk = 26
        targetSdk = 36
        versionCode = 6
        versionName = "0.1.5"
        manifestPlaceholders["updateRepository"] = providers.gradleProperty("dualremoteUpdateRepository").orElse("").get()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:2.11.0")
    implementation("androidx.core:core-ktx:1.19.1")
    constraints { implementation("androidx.collection:collection:1.5.0") }
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
