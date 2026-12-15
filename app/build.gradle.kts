plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.dualremote.android"
    compileSdk = 37
    sourceSets.getByName("main").kotlin.directories += rootProject.file("bridge/src/main/java").absolutePath
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "org.dualremote.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 19
        versionName = "0.1.18"
        manifestPlaceholders["updateRepository"] = providers.gradleProperty("dualremoteUpdateRepository").orElse("").get()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")
    implementation("androidx.tracing:tracing:1.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
