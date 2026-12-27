pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "greatpowers"

include(":shared")
include(":androidApp")
include(":benchmark")

if (providers.gradleProperty("waltzDesktop").orNull == "true") {
    include(":desktopApp")
}
