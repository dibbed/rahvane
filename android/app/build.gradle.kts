plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val offlineFixture = providers.environmentVariable("RAHVANE_OFFLINE_FIXTURE").orNull
val offlinePack = providers.environmentVariable("RAHVANE_OFFLINE_APP_PACK").orNull
val catalogFixture = providers.environmentVariable("RAHVANE_CATALOG_TEST_ASSETS").orNull

android {
    listOf("test", "androidTest").forEach { testSourceSet ->
        sourceSets.named(testSourceSet) { java.srcDir("src/gpsTest/java") }
    }
    if (offlineFixture != null) {
        sourceSets.named("androidTest") {
            java.srcDir("src/offlineAndroidTest/java")
            assets.srcDir(offlineFixture)
        }
    }
    sourceSets.named("main") {
        java.srcDir(if (offlinePack != null) "src/offlineApp/java" else "src/serverApp/java")
        if (offlinePack != null) assets.srcDir(offlinePack)
    }
    if (offlinePack != null) sourceSets.named("androidTest") {
        java.srcDir("src/offlineAppTest/java")
        if (catalogFixture != null) assets.srcDir(catalogFixture)
    }
    namespace = "io.rahvane.app"
    compileSdk = 36

    defaultConfig {
        applicationId = if (offlinePack != null) "io.rahvane.app.offline" else "io.rahvane.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = if (offlinePack != null) "0.1.0-gorgan-offline" else "0.1.0"
        buildConfigField("boolean", "OFFLINE_ROUTING", (offlinePack != null).toString())
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        debug {
            buildConfigField(
                "boolean", "GPS_PREVIEW",
                (providers.gradleProperty("rahvaneGpsPreview").orNull == "true").toString(),
            )
            buildConfigField(
                "boolean", "VOICE_PREVIEW",
                (providers.gradleProperty("rahvaneVoicePreview").orNull == "true").toString(),
            )
        }
        release {
            buildConfigField("boolean", "GPS_PREVIEW", "false")
            buildConfigField("boolean", "VOICE_PREVIEW", "false")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin {
    jvmToolchain(17)
}
dependencies {
    if (offlinePack != null) {
        implementation("io.github.rallista:valhalla-mobile:0.6.1")
        implementation("io.github.rallista:valhalla-models:0.5.0")
        implementation("io.github.rallista:valhalla-models-config:0.5.0")
        implementation("com.squareup.moshi:moshi-kotlin:1.15.1")
    }
    if (offlineFixture != null) {
        androidTestImplementation("io.github.rallista:valhalla-mobile:0.6.1")
        androidTestImplementation("io.github.rallista:valhalla-models:0.5.0")
        androidTestImplementation("io.github.rallista:valhalla-models-config:0.5.0")
        androidTestImplementation("com.squareup.moshi:moshi-kotlin:1.15.1")
    }
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.maplibre.gl:android-sdk:11.11.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.10.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
