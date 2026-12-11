plugins {
    alias(libs.plugins.androidTest)
}

val paperDriver = providers.gradleProperty("paperMeasureDriver").orNull == "true"

android {
    namespace = "io.github.ray.greatpowers.benchmark"
    compileSdk = 37

    defaultConfig {
        minSdk = 24
        targetSdk = 36
        testInstrumentationRunner = if (paperDriver) "io.github.ray.greatpowers.benchmark.PaperRunner"
            else "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    // Pure geometry without Android classes; :shared's jvmTest compiles it too, to unit-test it.
    sourceSets.getByName("main").kotlin.apply {
        if (paperDriver) {
            directories.clear()
            srcDir("src/paper/kotlin")
        }
        srcDir("src/geometry/kotlin")
    }

    targetProjectPath = ":androidApp"
    if (paperDriver) require(providers.gradleProperty("benchmarkIdSuffix").orNull == ".measure")
    experimentalProperties["android.experimental.self-instrumenting"] = !paperDriver
}

if (paperDriver) configurations.configureEach {
    // The app under instrumentation already owns these runtime classes.
    exclude(group = "androidx.lifecycle")
    exclude(group = "androidx.startup")
    exclude(group = "androidx.collection")
    exclude(group = "androidx.core", module = "core")
}

dependencies {
    implementation(libs.androidxTestExtJunit)
    if (paperDriver) {
        implementation(libs.composeUiTestJunit4)
        implementation(libs.androidxTestRunner)
    } else {
        implementation(libs.benchmarkMacroJunit4)
        implementation(libs.uiautomator)
    }
}
