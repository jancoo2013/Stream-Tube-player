// SPDX-License-Identifier: GPL-3.0-or-later
plugins { alias(libs.plugins.android.application) }

android {
    namespace = "com.jancoo2013.extractorlab"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.jancoo2013.extractorlab"
        minSdk = 33
        targetSdk = 36
        versionCode = 6
        versionName = "0.3.2-public-playback"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/upstreamLicense"))
    sourceSets.getByName("main").java.srcDir("../extractor-shared/src/main/java")
    sourceSets.getByName("test").java.srcDir("../extractor-shared/src/test/java")
}
dependencies {
    constraints {
        implementation("com.google.guava:guava:33.7.2-android") {
            because("Patched Android release for CVE-2026-102554 in Media3's transitive Guava")
        }
    }
    implementation("net.newpipe:extractor:v0.27.1")
    implementation("org.mozilla:rhino:1.8.1") // Pinned extractor interpreter API
    implementation("androidx.media3:media3-datasource-okhttp:1.8.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-ui:1.8.0")
    testImplementation("junit:junit:4.13.2")
}
