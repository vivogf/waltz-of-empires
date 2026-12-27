import java.net.URI
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.kotlinSerialization)
}

val target = providers.gradleProperty("waltzDesktopTarget").orElse("host").get()
require(target == "host" || target == "windows-x64") { "waltzDesktopTarget must be host or windows-x64" }

val hostedUrl = providers.gradleProperty("friendsHostedUrl").orElse("")
val hostedResources = layout.buildDirectory.dir("generated/friendsHost")
val generateFriendsHost = tasks.register("generateFriendsHost") {
    inputs.property("friendsHostedUrl", hostedUrl)
    outputs.dir(hostedResources)
    doLast {
        val value = hostedUrl.get()
        if (value.isNotEmpty()) {
            val url = URI(value)
            val host = url.host.orEmpty()
            val authority = if (url.port == -1) host else "$host:${url.port}"
            require(url.scheme == "https" && url.rawAuthority == authority && host.contains('.') && host.length <= 253 &&
                host.substringAfterLast('.').firstOrNull()?.isLetter() == true &&
                url.rawUserInfo == null && url.rawQuery == null && url.rawFragment == null &&
                url.rawPath in setOf("", "/", "/waltz", "/waltz/") &&
                (url.port == -1 || url.port in 1..65535)) {
                "friendsHostedUrl must be an HTTPS DNS address with an optional /waltz prefix"
            }
        }
        val folder = hostedResources.get().asFile
        folder.mkdirs()
        folder.resolve("friends-hosted-url").writeText(value)
    }
}


kotlin {
    jvm {
        compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
    }
    sourceSets {
        jvmMain {
            kotlin.srcDir("../friendsCommon/src/main/kotlin")
            kotlin.srcDir("../audioCommon/src/main/kotlin")
            resources.srcDir(generateFriendsHost)
        }
        jvmMain.dependencies {
            implementation(project(":shared"))
            implementation("com.google.crypto.tink:tink:1.24.0")
            implementation("com.google.zxing:core:3.5.4")
            val composeVersion = libs.versions.composeMultiplatform.get()
            val desktop = if (target == "windows-x64") {
                "org.jetbrains.compose.desktop:desktop-jvm-windows-x64:$composeVersion"
            } else compose.desktop.currentOs
            implementation(desktop)
            implementation(libs.kotlinxCoroutinesSwing)
        }
        jvmTest.dependencies {
            implementation(libs.kotlinTest)
            implementation(libs.kotlinxCoroutinesTest)
            implementation(libs.kotlinTestJunit)
            implementation(libs.composeUiTestJunit4)
        }
    }
}

val jvmRuntimeClasspath = configurations.named("jvmRuntimeClasspath") {
    // The JetBrains bridge and its AndroidX counterpart have the same jar filename.
    exclude(group = "org.jetbrains.compose.runtime", module = "runtime-saveable-desktop")
    exclude(group = "org.jetbrains.compose.runtime", module = "runtime-desktop")
}

tasks.register<Sync>("stageDesktop") {
    from(tasks.named("jvmJar"))
    from(jvmRuntimeClasspath)
    into(layout.buildDirectory.dir("desktop/$target/app"))
}

tasks.register<JavaExec>("runDesktop") {
    dependsOn("stageDesktop")
    mainClass.set("io.github.ray.greatpowers.desktop.MainKt")
    classpath(fileTree(layout.buildDirectory.dir("desktop/$target/app")) { include("*.jar") })
    providers.gradleProperty("waltzCore").orNull?.let { systemProperty("waltz.core", it) }
    providers.gradleProperty("waltzData").orNull?.let { systemProperty("waltz.data", it) }
    require(target == "host") { "Use the host target to run on this machine" }
}

tasks.named<Test>("jvmTest") {
    val core = providers.gradleProperty("waltzCore")
    inputs.file(core).optional()
    core.orNull?.let { systemProperty("waltz.core", it) }
    systemProperty("java.awt.headless", "true")
    providers.gradleProperty("waltzHostedFixture").orNull?.let { fixture ->
        val folder = file(fixture)
        systemProperty("waltz.hosted.fixture", folder.absolutePath)
        systemProperty("jdk.net.hosts.file", folder.resolve("hosts").absolutePath)
        systemProperty("javax.net.ssl.trustStore", folder.resolve("trusted.jks").absolutePath)
        systemProperty("javax.net.ssl.trustStoreType", "JKS")
    }
    maxHeapSize = "2g"
}
