import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.BuiltArtifactsLoader
import java.io.ByteArrayOutputStream
import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
}

val repoRoot: File = rootDir.parentFile
val coreAar: File = file("libs/core.aar")

// Opt-in only. With no property, androidTest stays on the debug variant.
// -PtestBuildType=benchmark builds the androidTest APK against the benchmark app.
val requestedTestBuildType = providers.gradleProperty("testBuildType").orElse("debug").get()
require(requestedTestBuildType == "debug" || requestedTestBuildType == "benchmark") {
    "testBuildType must be debug or benchmark, got: $requestedTestBuildType"
}
logger.lifecycle("androidApp testBuildType=$requestedTestBuildType")

// Builds libs/core.aar with gomobile (scripts/bind-core.sh) when it is missing or older than any
// Go source it is built from. F-Droid and fresh clones rely on this: the AAR is never committed.
val bindCore = tasks.register<Exec>("bindCore") {
    group = "build"
    description = "Builds libs/core.aar from core/ with the pinned gomobile."
    val aar = coreAar
    val sources = listOf(
        File(repoRoot, "core"),
        File(repoRoot, "third_party/godip"),
        File(repoRoot, "scripts/bind-core.sh"),
        File(repoRoot, "scripts/check-16k.sh"),
    )
    val coreBin = File(repoRoot, "core/bin")
    onlyIf("core.aar is missing or older than the Go sources") {
        if (!aar.exists()) return@onlyIf true
        val built = aar.lastModified()
        sources.any { root ->
            root.walkTopDown()
                .onEnter { it != coreBin && it.name != ".git" }
                .any { it.isFile && it.lastModified() > built }
        }
    }
    workingDir = repoRoot
    // A Gradle daemon started from an IDE may lack the Homebrew paths where go lives on macOS.
    environment("PATH", listOfNotNull(System.getenv("PATH"), "/opt/homebrew/bin", "/usr/local/go/bin", "/usr/local/bin").joinToString(":"))
    commandLine("bash", File(repoRoot, "scripts/bind-core.sh").absolutePath)
}

tasks.named("preBuild") { dependsOn(bindCore) }

// AppIdentityTest reads these repository files directly. As declared inputs, an edit to any of
// them reruns the unit tests instead of leaving an old green result UP-TO-DATE.
tasks.withType<Test>().configureEach {
    inputs.files(
        File(repoRoot, "fastlane"),
        File(repoRoot, "fdroid"),
        File(repoRoot, "scripts/fdroid-local-build.sh"),
        File(repoRoot, "android/maestro"),
        File(repoRoot, "android/benchmark/src"),
        File(repoRoot, "android/androidApp/src/androidTest"),
        File(repoRoot, "android/androidApp/src/main/res"),
        File(repoRoot, "android/shared/src/commonMain/composeResources"),
        File(repoRoot, "android/shared/src/commonMain/kotlin/io/github/ray/greatpowers/shared/ui/SourceCode.kt"),
        File(repoRoot, "THIRD_PARTY.md"),
        File(repoRoot, "docs/RELEASE.md"),
        File(repoRoot, "docs/release-build.md"),
    ).withPropertyName("appIdentityFiles").withPathSensitivity(PathSensitivity.RELATIVE)
}

// Release signing reads android/keystore.properties (git-ignored; see keystore.properties.example).
// Without the file the release build still succeeds and writes unsigned artifacts, which is what
// F-Droid and the reproducibility check build.
val keystoreFile: File = rootProject.file("keystore.properties")
val keystore: Properties? = keystoreFile.takeIf { it.isFile }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }
}

android {
    namespace = "io.github.ray.greatpowers"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.waltzofempires"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Go ships libgojni.so only for these two ABIs; without the filter Compose's 32-bit
        // libraries would make 32-bit devices install the app and crash on load.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    // BuildConfig.BUILD_TYPE tells the benchmark build from release (allMapsFor in MainActivity).
    buildFeatures {
        buildConfig = true
    }

    androidResources {
        localeFilters += listOf("en", "ru")
    }

    // Debug builds also ship the crafted scenario saves of the androidTest assets, so Maestro
    // flows can open them with the debug launch extra "scenario" (MainActivity).
    sourceSets {
        getByName("debug") {
            assets.srcDir("src/androidTest/assets")
        }
        // Shared by the JVM label test and the instrumented timing harness.
        getByName("test") {
            kotlin.srcDir("src/timingLabel/kotlin")
        }
        getByName("androidTest") {
            kotlin.srcDir("src/timingLabel/kotlin")
        }
    }

    signingConfigs {
        keystore?.let { ks ->
            create("release") {
                fun prop(name: String): String =
                    ks.getProperty(name) ?: error("keystore.properties: missing $name")
                storeFile = file(prop("storeFile").replaceFirst(Regex("^~(?=/)"), System.getProperty("user.home")))
                storePassword = prop("storePassword")
                keyAlias = prop("keyAlias")
                keyPassword = prop("keyPassword")
            }
        }
    }

    // The KMP :shared module has no lint task of its own; the app's lint also checks it.
    lint {
        checkDependencies = true
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystore != null) signingConfigs.getByName("release") else null
        }
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
            // The bot timing androidTest (-PtestBuildType=benchmark) calls app classes directly,
            // and the benchmark-only AnimationBenchmarkActivity is started by name; R8 would rename
            // or drop them, so this build type keeps the code unshrunk.
            isMinifyEnabled = false
            isShrinkResources = false
            // -PbenchmarkIdSuffix=.measure installs a measurement build beside the real app, never over it.
            providers.gradleProperty("benchmarkIdSuffix").orNull?.let { applicationIdSuffix = it }
        }
    }

    testBuildType = requestedTestBuildType
}

abstract class WriteTimingBuildTypeTask : DefaultTask() {
    @get:Input
    abstract val buildType: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun write() {
        val pkg = outputDir.get().asFile.resolve("io/github/ray/greatpowers/bot")
        pkg.mkdirs()
        // The constant is the app variant AGP attached this androidTest to.
        pkg.resolve("ConfiguredBuildType.kt").writeText(
            "package io.github.ray.greatpowers.bot\n\n" +
                "internal const val CONFIGURED_BUILD_TYPE: String = \"${buildType.get()}\"\n",
        )
    }
}

androidComponents {
    onVariants { variant ->
        val androidTest = variant.androidTest ?: return@onVariants
        val kotlinSources = androidTest.sources.kotlin
            ?: error("androidTest has no Kotlin sources for ${variant.name}")
        val writeTask = tasks.register<WriteTimingBuildTypeTask>(
            "writeTimingBuildType${variant.name.replaceFirstChar { it.uppercase() }}",
        ) {
            buildType.set(variant.buildType)
        }
        kotlinSources.addGeneratedSourceDirectory(
            writeTask,
            WriteTimingBuildTypeTask::outputDir,
        )
    }
}

// The release APK signed with the debug key, for a phone that has the debug build installed:
// the same certificate lets `adb install -r` update the app in place and keep its saves, where
// a release key would make the update fail and an uninstall would delete them.
abstract class DebugSignReleaseTask : DefaultTask() {
    @get:InputFiles
    abstract val apkFolder: DirectoryProperty

    @get:Internal
    abstract val loader: Property<BuiltArtifactsLoader>

    @get:InputFile
    abstract val keystore: RegularFileProperty

    @get:Input
    abstract val storePassword: Property<String>

    @get:Input
    abstract val keyAlias: Property<String>

    @get:Input
    abstract val keyPassword: Property<String>

    @get:Internal
    abstract val buildTools: DirectoryProperty

    @get:OutputFile
    abstract val output: RegularFileProperty

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun sign() {
        val apk = loader.get().load(apkFolder.get())?.elements?.singleOrNull()?.outputFile
            ?: error("expected one release APK in ${apkFolder.get()}")
        val tools = buildTools.get().asFile
        val out = output.get().asFile
        val aligned = File(temporaryDir, "aligned.apk")
        exec.exec { commandLine(tools.resolve("zipalign"), "-f", "-p", "4", apk, aligned) }
        exec.exec {
            commandLine(
                tools.resolve("apksigner"), "sign",
                "--ks", keystore.get().asFile, "--ks-pass", "pass:${storePassword.get()}",
                "--ks-key-alias", keyAlias.get(), "--key-pass", "pass:${keyPassword.get()}",
                "--v1-signing-enabled", "false", "--v4-signing-enabled", "false", "--out", out, aligned,
            )
        }
        aligned.delete()
        val certs = ByteArrayOutputStream()
        exec.exec {
            commandLine(tools.resolve("apksigner"), "verify", "--print-certs", out)
            standardOutput = certs
        }
        val sha = Regex("certificate SHA-256 digest: ([0-9a-f]+)").find(certs.toString())?.groupValues?.get(1)
            ?: error("apksigner printed no SHA-256 for $out")
        logger.lifecycle("APK: ${out.absolutePath}")
        logger.lifecycle("Signer SHA-256: $sha")
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val debugSigning = android.signingConfigs.getByName("debug")
        tasks.register<DebugSignReleaseTask>("assembleReleaseDebugSigned") {
            group = "build"
            description = "Builds the release APK signed with the debug key (installs over the debug build)."
            apkFolder.set(variant.artifacts.get(SingleArtifact.APK))
            loader.set(variant.artifacts.getBuiltArtifactsLoader())
            keystore.set(debugSigning.storeFile ?: File(System.getProperty("user.home"), ".android/debug.keystore"))
            storePassword.set(debugSigning.storePassword ?: "android")
            keyAlias.set(debugSigning.keyAlias ?: "androiddebugkey")
            keyPassword.set(debugSigning.keyPassword ?: "android")
            buildTools.set(androidComponents.sdkComponents.sdkDirectory.map { it.dir("build-tools/${android.buildToolsVersion}") })
            output.set(layout.buildDirectory.file("outputs/apk/releaseDebugSigned/androidApp-release-debugsigned.apk"))
            outputs.upToDateWhen { false }
        }
    }
}
dependencies {
    implementation(project(":shared"))
    implementation(libs.androidxActivityCompose)
    implementation(libs.kotlinxCoroutinesAndroid)
    implementation(files(coreAar).builtBy(bindCore))

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinTest)

    androidTestImplementation(libs.androidxTestExtJunit)
    androidTestImplementation(libs.androidxTestRunner)
    androidTestImplementation(libs.composeUiTestJunit4)
    androidTestImplementation(libs.kotlinTest)
    androidTestImplementation(libs.uiautomator)
}
