pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Only for the private build (its own build file is not published).
        if (file("app/privat.gradle.kts").exists()) maven("https://jitpack.io")
    }
}
rootProject.name = "LiDio"
include(":app")
// Card 3ea010a2: LiBurn's core (USB Bulk-Only + SCSI-MMC) for playing and ripping audio CDs from a USB drive
include(":liburn-kern")
project(":liburn-kern").projectDir = file("../../LiBurn/kern")
