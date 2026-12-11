plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    android {
        namespace = "io.github.ray.greatpowers.shared"
        compileSdk = 37
        minSdk = 24
        // Compose resources (strings, fonts, map assets) need Android resources in this module.
        androidResources { enable = true }
    }

    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.composeRuntime)
            api(libs.composeFoundation)
            api(libs.composeUi)
            api(libs.composeMaterial3)
            api(libs.composeComponentsResources)
            api(libs.kotlinxSerializationJson)
            api(libs.kotlinxCoroutinesCore)
        }
        // The benchmark module (com.android.test) has no JVM tests; its pure geometry is tested here.
        jvmTest { kotlin.srcDir("../benchmark/src/geometry/kotlin") }
        jvmTest.dependencies {
            implementation(libs.kotlinTest)
            implementation(libs.kotlinTestJunit)
            implementation(libs.kotlinxCoroutinesTest)
            implementation(libs.kotlinxCoroutinesSwing)
            implementation(libs.composeUiTestJunit4)
            implementation(compose.desktop.currentOs)
        }
    }
}

compose.resources {
    packageOfResClass = "io.github.ray.greatpowers.shared.resources"
    publicResClass = true
}

// The Compose UI tests capture full-screen frames through Skiko. One long-lived 512 MB worker
// dies under that load (an EOFException, or a SIGSEGV in a Skiko font finalizer on the Reference
// Cleaner thread). A roomier heap and a fresh worker every 20 classes keep the native state small.
tasks.withType<Test>().configureEach {
    maxHeapSize = "2g"
    setForkEvery(20)
}
