import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
check(providers.gradleProperty("extractorLabRepo").isPresent) { "Build pinned NewPipeExtractor first; supply -PextractorLabRepo" }

android {
    namespace = "com.jancoo2013.videoplayer"
    compileSdk = catalog.findVersion("compileSdk").get().requiredVersion.toInt()
    ndkVersion = catalog.findVersion("ndk").get().requiredVersion
    sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/rustJniLibs"))
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/rustAssets"))
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/streamLabAssets"))
    sourceSets.getByName("main").java.srcDir("../extractor-shared/src/main/java")
    sourceSets.getByName("test").java.srcDir("../extractor-shared/src/test/java")
    sourceSets.getByName("main").assets.srcDir("../extractor-lab/src/main/assets")

    defaultConfig {
        applicationId = "com.jancoo2013.videoplayer"
        minSdk = 33
        targetSdk = catalog.findVersion("targetSdk").get().requiredVersion.toInt()
        versionCode = 39
        versionName = "1.6-beta6"
        ndk { abiFilters += "arm64-v8a" }
    }

    testOptions.unitTests.isIncludeAndroidResources = true

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    constraints {
        implementation("com.google.guava:guava:33.7.2-android") {
            because("Patched Android release for CVE-2026-102554 in Media3's transitive Guava")
        }
    }
    implementation("net.newpipe:extractor:v0.27.1")
    implementation("org.jsoup:jsoup:1.24.1") // Same verified version used by the extractor; parses inert Takeout fragments.
    implementation("org.mozilla:rhino:1.8.1") // Pinned extractor interpreter API
    implementation("androidx.media3:media3-datasource-okhttp:1.8.0")
    implementation(catalog.findLibrary("activity-compose").get())
    implementation(platform(catalog.findLibrary("compose-bom").get()))
    implementation(catalog.findLibrary("compose-ui-core").get())
    implementation("androidx.compose.foundation:foundation")
    implementation(catalog.findLibrary("compose-material3").get())
    implementation(catalog.findLibrary("media3-player").get())
    implementation("androidx.media3:media3-session:1.8.0")
    implementation(catalog.findLibrary("media3-ui").get())
    implementation(catalog.findLibrary("media3-hls").get())
    implementation(catalog.findLibrary("media3-dash").get())
    testImplementation(catalog.findLibrary("junit").get())
    testImplementation("org.robolectric:robolectric:4.16.1")
}

// Build explicitly with scripts/build-android-native.sh before Gradle.
// Never silently ship a JNI APK without its native library or license.
val verifyRustInputs = tasks.register("verifyRustInputs") {
    doLast {
        check(layout.buildDirectory.file("generated/rustJniLibs/arm64-v8a/libvideoplayer_bridge.so").get().asFile.isFile) {
            "Build native library first: bash scripts/build-android-native.sh"
        }
        for (name in listOf("video.mp4", "audio.m4a")) {
            check(layout.buildDirectory.file("generated/streamLabAssets/stream-lab/$name").get().asFile.isFile) {
                "Build lab fixtures first: bash scripts/build-stream-lab-fixtures.sh"
            }
        }
        check(layout.buildDirectory.file("generated/rustAssets/licenses/stream-tube-MIT.txt").get().asFile.isFile) {
            "Missing upstream MIT notice"
        }
    }
}
tasks.named("preBuild") { dependsOn(verifyRustInputs) }
