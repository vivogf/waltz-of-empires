import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.BuiltArtifactsLoader
import com.android.build.api.variant.HostTestBuilder
import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.cert.CertificateFactory
import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.kotlinSerialization)
}

val repoRoot: File = rootDir.parentFile
val coreAar: File = file("libs/core.aar")
val playServer = "https://great-powers.xmpp.site/waltz-play"
val requestedPlayUrl = providers.gradleProperty("waltzPlayUrl").orElse("").get()
val playQaPort = 18957
val playQaCertificate = providers.gradleProperty("waltzPlayQaCaFile").orNull?.let { file(it) }

val soundtrackNames = (0..4).map { "waltz_ambient_0$it.ogg" } +
    listOf("waltz_gong.ogg", "cue_battle.ogg", "cue_build.ogg", "cue_defeat.ogg", "cue_victory.ogg")
val soundtrackFiles = fileTree("src/main/res/raw") {
    include("*.ogg")
    include(soundtrackNames.map { it.removeSuffix(".ogg") + ".*" })
}
val silentPlay = providers.gradleProperty("waltzSilent").orElse("false")

abstract class ValidateSoundtrack : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val tracks: ConfigurableFileCollection

    @get:Input
    abstract val expectedNames: ListProperty<String>

    @get:Input
    abstract val play: Property<Boolean>

    @get:Input
    abstract val silent: Property<String>

    @TaskAction
    fun validate() {
        val files = tracks.files
        val actual = files.map { it.name }.toSet()
        val expected = expectedNames.get().toSet()
        require(actual.isEmpty() || actual == expected) {
            "Supply all ten soundtrack Ogg files or none. Missing: ${(expected - actual).sorted().joinToString()}. " +
                "Unexpected: ${(actual - expected).sorted().joinToString()}."
        }
        val empty = files.filter { !it.isFile || it.length() == 0L }
        require(empty.isEmpty()) { "Soundtrack files must be nonempty: ${empty.map { it.name }.sorted().joinToString()}." }
        if (play.get()) {
            val flag = silent.get()
            require(flag == "true" || flag == "false") { "-PwaltzSilent must be true or false." }
            if (flag == "true") {
                require(files.isEmpty()) { "Build with -PwaltzSilent=true from a tree without the soundtrack." }
            } else {
                require(files.isNotEmpty()) {
                    "Google Play requires the full soundtrack. Public builds without it must set -PwaltzSilent=true."
                }
            }
        }
    }
}

val validateSoundtrack = tasks.register<ValidateSoundtrack>("validateSoundtrack") {
    tracks.from(soundtrackFiles)
    expectedNames.set(soundtrackNames)
    play.set(false)
    silent.set("false")
}
val validatePlaySoundtrack = tasks.register<ValidateSoundtrack>("validatePlaySoundtrack") {
    tracks.from(soundtrackFiles)
    expectedNames.set(soundtrackNames)
    play.set(true)
    silent.set(silentPlay)
}
tasks.named("preBuild") { dependsOn(validateSoundtrack) }

val validatePlayFriendsUrl = tasks.register("validatePlayFriendsUrl") {
    inputs.property("requestedPlayUrl", requestedPlayUrl)
    doLast {
        require(requestedPlayUrl == playServer) {
            "For Google Play, set -PwaltzPlayUrl=$playServer explicitly."
        }
    }
}
tasks.matching { it.name == "prePlayFriendsBuild" }.configureEach {
    dependsOn(validatePlayFriendsUrl, validatePlaySoundtrack)
}

abstract class PreparePlayQaTrust : DefaultTask() {
    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val certificateFile: RegularFileProperty

    @get:OutputDirectory
    abstract val resources: DirectoryProperty

    @TaskAction
    fun prepare() {
        val certificate = certificateFile.orNull?.asFile
            ?: error("For Play QA, set -PwaltzPlayQaCaFile to the public localhost certificate.")
        val certificates = certificate.inputStream().buffered().use {
            CertificateFactory.getInstance("X.509").generateCertificates(it)
        }
        require(certificates.size == 1) { "The Play QA trust file must contain exactly one certificate." }
        val output = resources.file("raw/play_qa_ca.cer").get().asFile
        output.parentFile.mkdirs()
        output.writeBytes(certificates.single().encoded)
    }
}

// Opt-in only. With no property, androidTest stays on the debug variant.
// -PtestBuildType=benchmark builds the androidTest APK against the benchmark app.
val requestedTestBuildType = providers.gradleProperty("testBuildType").orElse("debug").get()
require(requestedTestBuildType == "debug" || requestedTestBuildType == "benchmark") {
    "testBuildType must be debug or benchmark, got: $requestedTestBuildType"
}
logger.lifecycle("androidApp testBuildType=$requestedTestBuildType")

// Opt-in only. With no property, the UI test build type does not exist, so debug and friends
// keep their own identities. -PwaltzTest=true adds the "waltzTest" build type for UI tests.
val waltzTest = providers.gradleProperty("waltzTest").orNull == "true"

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

    // Debug builds and the opt-in waltzTest UI test build also ship the crafted scenario saves
    // of the androidTest assets, so flows can open them with the launch extra "scenario" (MainActivity).
    sourceSets {
        getByName("main").kotlin.directories += "../audioCommon/src/main/kotlin"
        maybeCreate("friends").apply {
            kotlin.srcDir("../friendsCommon/src/main/kotlin")
            res.srcDir("src/online/res")
        }
        for (variant in listOf("playFriends", "playQa")) {
            maybeCreate(variant).apply {
                kotlin.srcDirs("src/friends/kotlin", "../friendsCommon/src/main/kotlin")
                res.srcDirs("src/online/res", "src/play/res")
                manifest.srcFile("src/play/AndroidManifest.xml")
            }
            maybeCreate("test${variant.replaceFirstChar { it.uppercase() }}").kotlin.srcDir("src/testPlay/kotlin")
        }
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
        getByName("debug") {
            // No ".test" suffix: the opt-in "waltzTest" build type carries it.
        }
        if (waltzTest) {
            create("waltzTest") {
                initWith(getByName("debug"))
                applicationIdSuffix = ".test"
                matchingFallbacks += listOf("debug")
            }
        }
        create("friends") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".unifiedtest"
            signingConfig = signingConfigs.getByName("debug")
            val hostedUrl = providers.gradleProperty("friendsHostedUrl").orElse("").get()
            val hostedEndpoint = if (hostedUrl.isEmpty()) "" else {
                val uri = runCatching { URI(hostedUrl) }.getOrNull()
                val host = uri?.host.orEmpty()
                require(uri?.scheme == "https" && host.contains('.') && host.length <= 253 &&
                    host.substringAfterLast('.').firstOrNull()?.isLetter() == true &&
                    uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
                    uri.rawPath in setOf("", "/", "/waltz", "/waltz/") &&
                    (uri.port == -1 || uri.port in 1..65535)) {
                    "friendsHostedUrl must be an HTTPS DNS address with an optional /waltz prefix"
                }
                val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
                "https://${host.lowercase()}$port${uri.rawPath.removeSuffix("/")}"
            }
            buildConfigField("String", "FRIENDS_HOSTED_URL", "\"$hostedEndpoint\"")
            buildConfigField("boolean", "FRIENDS_FIXED_SERVER", "false")
            buildConfigField("int", "FRIENDS_QA_PORT", "0")
            matchingFallbacks += listOf("debug")
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystore != null) signingConfigs.getByName("release") else null
        }
        create("playFriends") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            isDebuggable = false
            signingConfig = null
            val url = requestedPlayUrl.takeIf { it == playServer }.orEmpty()
            buildConfigField("String", "FRIENDS_HOSTED_URL", "\"$url\"")
            buildConfigField("boolean", "FRIENDS_FIXED_SERVER", "true")
            buildConfigField("int", "FRIENDS_QA_PORT", "0")
        }
        create("playQa") {
            initWith(getByName("playFriends"))
            matchingFallbacks += listOf("release")
            applicationIdSuffix = ".q23playqa"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "FRIENDS_HOSTED_URL", "\"\"")
            buildConfigField("boolean", "FRIENDS_FIXED_SERVER", "true")
            buildConfigField("int", "FRIENDS_QA_PORT", playQaPort.toString())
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

    if (waltzTest) {
        sourceSets {
            getByName("waltzTest") {
                assets.srcDir("src/androidTest/assets")
            }
        }
    }
    val offlineVariants = listOf("debug", "benchmark", "release") +
        if (waltzTest) listOf("waltzTest") else emptyList<String>()
    for (variant in offlineVariants) {
        sourceSets.getByName(variant).kotlin.srcDir("src/offline/kotlin")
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
    for (variantName in listOf("friends", "playFriends", "playQa")) {
        beforeVariants(selector().withBuildType(variantName)) { variant ->
            variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
        }
    }
    onVariants(selector().withBuildType("playFriends")) { variant ->
        variant.outputs.forEach {
            it.versionCode.set(3)
            it.versionName.set("0.3.0")
        }
    }
    onVariants(selector().withBuildType("playQa")) { variant ->
        variant.outputs.forEach {
            it.versionCode.set(3)
            it.versionName.set("0.3.0-qa")
        }
        val prepareTrust = tasks.register<PreparePlayQaTrust>("preparePlayQaTrust") {
            if (playQaCertificate != null) certificateFile.fileValue(playQaCertificate)
        }
        checkNotNull(variant.sources.res).addGeneratedSourceDirectory(prepareTrust, PreparePlayQaTrust::resources)
    }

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
    for (variant in listOf("friends", "playFriends", "playQa")) {
        add("${variant}Implementation", "com.google.crypto.tink:tink-android:1.24.0")
        add("${variant}Implementation", "com.google.zxing:core:3.5.4")
    }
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
