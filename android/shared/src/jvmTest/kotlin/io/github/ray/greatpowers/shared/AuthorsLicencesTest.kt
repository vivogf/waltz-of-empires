package io.github.ray.greatpowers.shared

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AGPL_PATH
import io.github.ray.greatpowers.shared.ui.AuthorsScreen
import io.github.ray.greatpowers.shared.ui.CONTACT_EMAIL
import io.github.ray.greatpowers.shared.ui.EB_GARAMOND_OFL_PATH
import io.github.ray.greatpowers.shared.ui.GO_LICENSE_PATH
import io.github.ray.greatpowers.shared.ui.GPL_PATH
import io.github.ray.greatpowers.shared.ui.PRIVACY_URL
import io.github.ray.greatpowers.shared.ui.SOURCE_URL
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Authors & Licenses (VAL-LEGAL-008): app licence, source link, copyright and no-warranty line,
 * privacy line and link, disclaimer, the shipped licence texts (GPL, AGPL, Go) and the font licence.
 */
@OptIn(ExperimentalTestApi::class)
class AuthorsLicencesTest {
    private val variants = fixtureVariants()

    private class RecordingUriHandler : UriHandler {
        val opened = mutableListOf<String>()
        override fun openUri(uri: String) {
            opened += uri
        }
    }

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()

    private fun ComposeUiTest.has(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.show(handler: UriHandler) {
        setContent {
            CompositionLocalProvider(LocalUriHandler provides handler) { AuthorsScreen(variants, onBack = {}) }
        }
    }

    @Test
    fun showsTheAppLicenceTheSourceLinkAndTheDisclaimer() = runAt {
        val handler = RecordingUriHandler()
        show(handler)
        val app = text("authors-app")
        listOf("GPL-3.0", "GNU General Public License").forEach { assertTrue(app.contains(it), it) }
        assertTrue(SOURCE_URL.startsWith("https://"), SOURCE_URL)
        assertEquals(SOURCE_URL, text("authors-source"))
        val disclaimer = text("authors-disclaimer")
        assertTrue(disclaimer.contains("Diplomacy®") && disclaimer.contains("Hasbro"), disclaimer)
        onNodeWithTag("authors-source").performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf(SOURCE_URL), handler.opened)
    }

    @Test
    fun aFailingLinkHandlerDoesNotCrashTheScreen() = runAt {
        show(object : UriHandler {
            override fun openUri(uri: String) = throw IllegalStateException("no browser")
        })
        onNodeWithTag("authors-source").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("authors-title").assertExists()
    }

    @Test
    fun showsTheFullEbGaramondLicenceWithBothCopyrightLines() = runAt {
        show(RecordingUriHandler())
        waitUntilAtLeastOneExists(hasTestTag("authors-font-licence"), 10_000)
        waitUntil(timeoutMillis = 10_000) { text("authors-font-licence").contains("SIL OPEN FONT LICENSE Version 1.1") }
        val ofl = text("authors-font-licence")
        assertTrue(ofl.contains("Copyright 2017 The EB Garamond Project Authors"), ofl.take(200))
        assertTrue(ofl.contains("Copyright 2025 Deborah Khodanovich (RCS citation glyphs)"), ofl.take(200))
    }

    @Test
    fun russianScreenKeepsTheSameLinkAndDisclaimerMarks() = runAt(locale = "ru") {
        show(RecordingUriHandler())
        assertEquals(SOURCE_URL, text("authors-source"))
        assertTrue(text("authors-app").contains("GPL-3.0"))
        val disclaimer = text("authors-disclaimer")
        assertTrue(disclaimer.contains("Diplomacy®") && disclaimer.contains("Hasbro"), disclaimer)
    }

    @Test
    fun showsTheCopyrightNoWarrantyAndPrivacyLinesWithAWorkingPrivacyLink() {
        for ((locale, warranty) in listOf("en" to "NO WARRANTY", "ru" to "БЕЗ КАКИХ-ЛИБО ГАРАНТИЙ")) runAt(locale = locale) {
            val handler = RecordingUriHandler()
            show(handler)
            val line = text("authors-warranty")
            assertTrue(line.contains("©") && line.contains("Waltz of Empires") && line.contains(warranty), line)
            assertTrue(text("authors-privacy").isNotBlank(), locale)
            assertEquals(PRIVACY_URL, text("authors-privacy-link"))
            onNodeWithTag("authors-privacy-link").performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf(PRIVACY_URL), handler.opened)
        }
        assertTrue(File("../../PRIVACY.md").isFile, "the privacy link leads to PRIVACY.md in the repository")
    }

    @Test
    fun showsTheContactAddressWithAMailLink() {
        for (locale in listOf("en", "ru")) runAt(locale = locale) {
            val handler = RecordingUriHandler()
            show(handler)
            assertTrue(text("authors-contact").isNotBlank(), locale)
            assertEquals(CONTACT_EMAIL, text("authors-contact-link"))
            onNodeWithTag("authors-contact-link").performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf("mailto:$CONTACT_EMAIL"), handler.opened)
        }
    }

    @Test
    fun everyLicenceTextOpensOnTapAndClosesAgain() = runAt {
        show(RecordingUriHandler())
        for ((id, mark) in listOf("gpl" to "GNU GENERAL PUBLIC LICENSE", "agpl" to "GNU AFFERO GENERAL PUBLIC LICENSE", "go" to "Copyright 2009 The Go Authors")) {
            assertFalse(has("licence-text:$id"), "$id is closed at first")
            onNodeWithTag("licence:$id").performScrollTo().performClick()
            waitUntil(timeoutMillis = 10_000) { has("licence-text:$id") && text("licence-text:$id").contains(mark) }
            onNodeWithTag("licence:$id").performScrollTo().performClick()
            waitForIdle()
            assertFalse(has("licence-text:$id"), "$id closes on a second tap")
        }
    }

    @Test
    fun bundledLicenceTextsAreTheRepositoryFiles() {
        assertContentEquals(File("../../LICENSE").readBytes(), runBlocking { Res.readBytes(GPL_PATH) })
        assertContentEquals(File("../../LICENSES/AGPL-3.0-or-later.txt").readBytes(), runBlocking { Res.readBytes(AGPL_PATH) })
        val go = runBlocking { Res.readBytes(GO_LICENSE_PATH) }.decodeToString()
        assertTrue(go.startsWith("Copyright 2009 The Go Authors.") && go.contains("Redistribution and use in source and binary forms"), go.take(200))
    }

    @Test
    fun bundledFontLicenceIsTheUnmodifiedUpstreamFile() {
        val upstream = File("../../third_party/fonts/ebgaramond/OFL.txt").readBytes()
        val bundled = runBlocking { Res.readBytes(EB_GARAMOND_OFL_PATH) }
        assertContentEquals(upstream, bundled)
    }
}
