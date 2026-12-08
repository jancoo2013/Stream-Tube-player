pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

val extractorRepo = providers.gradleProperty("extractorLabRepo").orNull
val verifiedRobolectricRepo = providers.environmentVariable("QA_ROBOLECTRIC_REPO").orNull

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Optional checksum-verified CI mirror for one test-only dependency.
        if (verifiedRobolectricRepo != null) {
            exclusiveContent {
                forRepository { maven { url = uri(verifiedRobolectricRepo) } }
                filter { includeModule("org.robolectric", "nativeruntime-dist-compat") }
            }
        }
        if (extractorRepo != null) {
            exclusiveContent {
                forRepository { maven { url = uri(extractorRepo) } }
                filter { includeModule("net.newpipe", "extractor") }
            }
            exclusiveContent {
                forRepository { maven { url = uri("https://jitpack.io") } }
                filter { includeModule("com.github.TeamNewPipe", "nanojson") }
            }
        }
    }
}

rootProject.name = "Videoplayer"
include(":app")

if (extractorRepo != null) include(":extractor-lab")
