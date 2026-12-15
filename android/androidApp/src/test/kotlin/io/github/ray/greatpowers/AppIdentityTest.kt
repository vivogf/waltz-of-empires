package io.github.ray.greatpowers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The app's name and applicationId (owner's choice, 2026-12-11) are written by hand in many files:
 * the device label, the home card, the store texts, the F-Droid recipe, and the Maestro flows,
 * scripts and benchmarks that start the app. The applicationId cannot change after the first
 * release, and a flow left on another id silently drives nothing, so every copy must agree.
 * The Kotlin package `io.github.ray.greatpowers` (the namespace) stays: players never see it.
 */
class AppIdentityTest {
    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "fastlane").isDirectory && File(it, "android").isDirectory }

    private fun file(path: String) = File(root, path)
    private fun read(path: String) = file(path).readText()

    private fun xmlString(path: String, name: String): String =
        Regex("""<string name="$name">([^<]*)</string>""").find(read(path))?.groupValues?.get(1)
            ?: error("$path has no string $name")

    @Test
    fun theBuildUsesTheChosenApplicationId() {
        val ids = Regex("""applicationId = "([^"]+)"""").findAll(read("android/androidApp/build.gradle.kts"))
            .map { it.groupValues[1] }.toList()
        assertEquals(listOf(APP_ID), ids)
    }

    @Test
    fun maestroFlowsAndScriptsStartThisApp() {
        val files = file("android/maestro").walk().filter { it.extension == "yaml" || it.extension == "sh" }.toList()
        val ids = files.flatMap { f ->
            Regex("""(?m)^(?:appId:\s*|PKG=)(\S+)""").findAll(f.readText()).map { f.name to it.groupValues[1] }
        }
        assertTrue("found ${ids.size} app ids", ids.size > 50)
        assertEquals(emptyList<Pair<String, String>>(), ids.filter { it.second != APP_ID })
    }

    @Test
    fun benchmarksTargetThisApp() {
        val manifest = Regex("""<package android:name="([^"]+)"""")
            .findAll(read("android/benchmark/src/main/AndroidManifest.xml")).map { it.groupValues[1] }.toList()
        assertEquals(listOf(APP_ID), manifest)
        val consts = file("android/benchmark/src").walk().filter { it.extension == "kt" }.flatMap { f ->
            Regex("""const val (?:PACKAGE|TARGET_PACKAGE|APP_ID|PKG) = "([^"]+)"""")
                .findAll(f.readText()).map { f.name to it.groupValues[1] }
        }.toList()
        assertTrue("found ${consts.size} package constants", consts.size >= 3)
        assertEquals(emptyList<Pair<String, String>>(), consts.filter { it.second != APP_ID })
    }

    /** Activity classes live in the namespace; since the app id differs, `$PACKAGE.MainActivity` names no class. */
    @Test
    fun benchmarksNameActivitiesByTheNamespace() {
        val classFromId = Regex("""\$\{?(?:PACKAGE|TARGET_PACKAGE|PKG|MEASURE|APP_ID)\}?/?\.\w*Activity""", RegexOption.IGNORE_CASE)
        val hits = listOf("android/benchmark/src", "android/maestro").flatMap { dir ->
            file(dir).walk().filter { it.extension == "kt" || it.extension == "sh" || it.extension == "yaml" }
                .flatMap { f -> classFromId.findAll(f.readText()).map { "${f.name}: ${it.value}" } }.toList()
        }
        assertEquals(emptyList<String>(), hits)
    }

    /**
     * The tools that start the app never write out the old id: not in a Maestro flow, script or README step,
     * and not as a benchmark constant (only the NAMESPACE constants may hold the Kotlin package).
     */
    @Test
    fun launchToolsNeverNameTheOldId() {
        val maestro = file("android/maestro").walk().filter { it.isFile && it.readText().contains(OLD_ID) }
            .map { it.relativeTo(root).path }.toList()
        assertEquals(emptyList<String>(), maestro)
        val literal = Regex("""^(?!.*\bNAMESPACE = ).*"$OLD_ID"""", RegexOption.MULTILINE)
        val measureFromNamespace = Regex("""\$\{?NAMESPACE\}?\.measure""")
        val benchmarks = file("android/benchmark/src").walk().filter { it.extension == "kt" }.flatMap { f ->
            (literal.findAll(f.readText()) + measureFromNamespace.findAll(f.readText())).map { "${f.name}: ${it.value.trim()}" }
        }.toList()
        assertEquals(emptyList<String>(), benchmarks)
    }

    /** Shell commands in instrumented tests ask for the running app, not a written-out id. */
    @Test
    fun instrumentedTestsDoNotWriteOutTheAppId() {
        val shellWithId = Regex("""(?:dumpsys \w+|am \w+(?:-\w+)?|pm \w+)[^"\n]*\bio\.github\.ray\.greatpowers\b""")
        val hits = file("android/androidApp/src/androidTest").walk().filter { it.extension == "kt" }
            .flatMap { f -> shellWithId.findAll(f.readText()).map { "${f.name}: ${it.value}" } }.toList()
        assertEquals(emptyList<String>(), hits)
    }

    @Test
    fun theFdroidRecipeIsNamedAfterTheApp() {
        assertEquals(listOf("$APP_ID.yml"), file("fdroid").list()!!.filter { it.endsWith(".yml") })
        assertTrue(Regex("""(?m)^AutoName: $NAME$""").containsMatchIn(read("fdroid/$APP_ID.yml")))
        assertTrue(Regex("""(?m)^APPID=$APP_ID$""").containsMatchIn(read("scripts/fdroid-local-build.sh")))
    }

    @Test
    fun everyVisibleNameIsTheSame() {
        val names = mapOf(
            "device en" to xmlString("android/androidApp/src/main/res/values/strings.xml", "app_name"),
            "device ru" to xmlString("android/androidApp/src/main/res/values-ru/strings.xml", "app_name"),
            "home en" to xmlString("android/shared/src/commonMain/composeResources/values/strings.xml", "app_title"),
            "home ru" to xmlString("android/shared/src/commonMain/composeResources/values-ru/strings.xml", "app_title"),
            "store en" to read("fastlane/metadata/android/en-US/title.txt").trim(),
            "store ru" to read("fastlane/metadata/android/ru/title.txt").trim(),
        )
        assertEquals(names.mapValues { NAME }, names)
        assertTrue("store title is at most 30 characters", NAME.length <= 30)
        assertFalse(NAME.contains("diplomacy", ignoreCase = true))
    }

    @Test
    fun theOldNameIsGoneFromWhatPlayersRead() {
        val texts = listOf(
            "android/androidApp/src/main/res",
            "android/shared/src/commonMain/composeResources/values",
            "android/shared/src/commonMain/composeResources/values-ru",
            "fastlane",
        ).flatMap { file(it).walk().filter { f -> f.extension == "xml" || f.extension == "txt" } } +
            file("fdroid/$APP_ID.yml")
        assertTrue(texts.size > 10)
        assertEquals(emptyList<String>(), texts.filter { it.readText().contains(OLD_NAME) }.map { it.path })
    }

    /**
     * The source link (GPL-3.0 §6) is the public repository (owner's choice, 2026-12-11). The old placeholder
     * link ([OLD_REPO]) pointed at an unrelated GitHub user's account, so no copy of it may stay.
     */
    @Test
    fun theSourceLinkIsThePublicRepository() {
        val sourceCode = "android/shared/src/commonMain/kotlin/io/github/ray/greatpowers/shared/ui/SourceCode.kt"
        val url = Regex("""const val SOURCE_URL\s*=\s*"([^"]+)"""").find(read(sourceCode))?.groupValues?.get(1)
        assertEquals(REPO_URL, url)
        val recipe = read("fdroid/$APP_ID.yml")
        listOf("SourceCode: $REPO_URL", "IssueTracker: $REPO_URL/issues", "Repo: $REPO_URL.git").forEach {
            assertTrue(it, Regex("""(?m)^${Regex.escape(it)}$""").containsMatchIn(recipe))
        }
        assertTrue(read("android/maestro/authors_licences.yaml").contains("""text: "$REPO_URL""""))
        val texts = listOf("THIRD_PARTY.md", "docs/RELEASE.md", "docs/release-build.md", sourceCode).map(::file) +
            file("fdroid").walk().filter { it.extension == "yml" } +
            file("android/maestro").walk().filter { it.isFile }
        assertTrue(texts.size > 10)
        assertEquals(emptyList<String>(), texts.filter { it.readText().contains(OLD_REPO) }.map { it.relativeTo(root).path })
    }

    /**
     * The public contact address (owner's choice, 2026-12-15) is written by hand in the docs, the store texts and
     * the F-Droid recipe; Play Console's privacy rules want it in the privacy policy. Every copy must match the app.
     */
    @Test
    fun theContactAddressIsTheSameEverywhere() {
        val sourceCode = "android/shared/src/commonMain/kotlin/io/github/ray/greatpowers/shared/ui/SourceCode.kt"
        val email = Regex("""const val CONTACT_EMAIL\s*=\s*"([^"]+)"""").find(read(sourceCode))?.groupValues?.get(1)
        assertEquals(CONTACT_EMAIL, email)
        val copies = listOf(
            "PRIVACY.md", "SECURITY.md", "README.md", "README.ru.md", "CONTRIBUTING.md", "docs/RELEASE.md",
            "fastlane/metadata/android/en-US/full_description.txt", "fastlane/metadata/android/ru/full_description.txt",
        )
        assertEquals(emptyList<String>(), copies.filter { !read(it).contains(CONTACT_EMAIL) })
        assertTrue(Regex("""(?m)^AuthorEmail: ${Regex.escape(CONTACT_EMAIL)}$""").containsMatchIn(read("fdroid/$APP_ID.yml")))
    }

    private companion object {
        const val CONTACT_EMAIL = "waltz_of_empires@proton.me"
        const val REPO_URL = "https://github.com/vivogf/waltz-of-empires"
        // Split so that the tree holds no copy of the old link, not even here.
        const val OLD_REPO = "github.com" + "/ray/greatpowers"
        const val NAME = "Waltz of Empires"
        const val APP_ID = "com.waltzofempires"
        const val OLD_NAME = "Great Powers"
        const val OLD_ID = "io.github.ray.greatpowers"
    }
}
