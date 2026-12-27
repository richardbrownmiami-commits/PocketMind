plugins { alias(libs.plugins.android.application); alias(libs.plugins.kotlin.android); alias(libs.plugins.kotlin.compose); alias(libs.plugins.ksp) }
val releaseStoreFile = System.getenv("POCKETMIND_RELEASE_STORE_FILE")
val releaseStorePassword = System.getenv("POCKETMIND_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = System.getenv("POCKETMIND_RELEASE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("POCKETMIND_RELEASE_KEY_PASSWORD")
val hasPermanentReleaseSigning = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { !it.isNullOrBlank() && it != "null" }

android {
    namespace = "com.pocketmind"
    compileSdk = 35
    defaultConfig { applicationId = "com.pocketmind"; minSdk = 30; targetSdk = 30; versionCode = 2; versionName = "0.1.1"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += setOf("armeabi-v7a") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            // GitHub release builds use a permanent keystore supplied through Actions Secrets.
            // Debug signing remains available only for local builds without release credentials.
            signingConfig = if (hasPermanentReleaseSigning) {
                signingConfigs.create("pocketmindRelease") {
                    storeFile = file(releaseStoreFile!!)
                    storePassword = releaseStorePassword
                    keyAlias = releaseKeyAlias
                    keyPassword = releaseKeyPassword
                }
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    lint { disable += "ExpiredTargetSdkVersion" }
    testOptions { unitTests { isIncludeAndroidResources = true } }
}
configurations.configureEach { exclude(group = "androidx.graphics", module = "graphics-path") }
ksp { arg("room.schemaLocation", "$buildDir/room-schemas") }
dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.material3)
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.media)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.okhttp)
    ksp(libs.room.compiler)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    // Use a real org.json implementation in local JVM tests instead of Android stub methods.
    testImplementation("org.json:json:20240303")
    testImplementation(libs.robolectric)
    testImplementation(libs.room.testing)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}

// Robolectric fetches Android framework jars at test time; use Maven Central canonical host to avoid repo1 rate limits.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
}

