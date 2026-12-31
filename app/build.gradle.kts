import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins { alias(libs.plugins.android.application); alias(libs.plugins.kotlin.android); alias(libs.plugins.kotlin.compose); alias(libs.plugins.ksp) }
val releaseStoreFile = System.getenv("POCKETMIND_RELEASE_STORE_FILE")
val releaseStorePassword = System.getenv("POCKETMIND_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = System.getenv("POCKETMIND_RELEASE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("POCKETMIND_RELEASE_KEY_PASSWORD")
val ooxmlWebjar by configurations.creating
val generatedOfficeAssets = layout.buildDirectory.dir("generated/office-assets")
val hasReleaseSigning = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { !it.isNullOrBlank() && it != "null" }

android {
    namespace = "com.pocketmind"
    compileSdk = 36
    defaultConfig { applicationId = "com.pocketmind"; minSdk = 30; targetSdk = 30; versionCode = 3; versionName = "0.1.2"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += setOf("armeabi-v7a") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            // CI supplies the password-protected, development-only test keystore.
            // Local builds without signing environment variables use the standard debug key.
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.create("pocketmindTest") {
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
    ooxmlWebjar("org.webjars.npm:silurus__ooxml:0.80.2")
    implementation("androidx.webkit:webkit:1.9.0")
    implementation("app.opendocument:odr-core-android:7.5.2")
    implementation("com.tom-roush:pdfbox-android:2.0.27.1")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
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
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
}


// Bundle the offline OOXML renderer from its MIT-licensed Maven WebJar.
// Only dist runtime files are shipped; no runtime network fetches are used.
android.sourceSets.getByName("main").assets.srcDir(generatedOfficeAssets)
val packageOfficeRenderer = tasks.register("packageOfficeRenderer") {
    inputs.files(ooxmlWebjar)
    outputs.dir(generatedOfficeAssets)
    doLast {
        val jar = ooxmlWebjar.singleFile
        val outDir = generatedOfficeAssets.get().asFile.apply { mkdirs() }
        ZipFile(jar).use { source ->
            val marker = source.entries().asSequence()
                .firstOrNull { !it.isDirectory && it.name.endsWith("dist/docx.mjs") }
                ?: error("OOXML renderer WebJar has no dist/docx.mjs")
            val root = marker.name.removeSuffix("dist/docx.mjs")
            ZipOutputStream(
                BufferedOutputStream(FileOutputStream(File(outDir, "ooxml.zip")))
            ).use { output ->
                val entries = source.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory || !entry.name.startsWith(root)) continue
                    val name = entry.name.removePrefix(root).removePrefix("dist/")
                    if (name.isBlank() || name.startsWith("types/") ||
                        name.endsWith(".d.ts") || name == "node.mjs"
                    ) continue
                    output.putNextEntry(ZipEntry(name))
                    source.getInputStream(entry).use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
        }
        File(outDir, "ooxml-version.txt").writeText("0.80.2")
    }
}
tasks.named("preBuild").configure { dependsOn(packageOfficeRenderer) }
