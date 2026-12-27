package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.shared.ui.MapLabelLanguage
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class DesktopSettingsTest {
    @Test
    fun mapLabelLanguageDefaultsToAutoAndPersistsIndependentlyOfInterfaceLanguage() = runBlocking {
        val scratch = Files.createTempDirectory("waltz-map-language-")
        val target = scratch.resolve("settings.properties")
        try {
            Files.writeString(target, "language=en\n")
            val initial = DesktopSettings(target)
            try {
                assertEquals(MapLabelLanguage.Auto, initial.mapLabelLanguage.value)
            } finally {
                initial.finish()
            }
            for (language in listOf(MapLabelLanguage.Russian, MapLabelLanguage.English, MapLabelLanguage.Auto)) {
                val settings = DesktopSettings(target)
                try {
                    settings.setMapLabelLanguage(language)
                    assertEquals(language, settings.mapLabelLanguage.value)
                    assertTrue(settings.finish())
                } finally {
                    settings.finish()
                }
                val reopened = DesktopSettings(target)
                try {
                    assertEquals(language, reopened.mapLabelLanguage.value)
                    assertEquals("en", reopened.language)
                } finally {
                    reopened.finish()
                }
            }
            Files.writeString(target, "mapLabelLanguage=invalid\n")
            val invalid = DesktopSettings(target)
            try {
                assertEquals(MapLabelLanguage.Auto, invalid.mapLabelLanguage.value)
            } finally {
                invalid.finish()
            }
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    @Test
    fun queuedChangesAreResponsiveAndCloseWaitsForTheNewestSnapshot() = runBlocking {
        val scratch = Files.createTempDirectory("waltz-settings-")
        val target = scratch.resolve("settings.properties")
        Files.writeString(target, "extra=kept\n")
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val writes = CopyOnWriteArrayList<String>()
        val settings = DesktopSettings(target, replaceFile = { path, bytes ->
            val config = Properties().apply { load(ByteArrayInputStream(bytes)) }
            writes.add(config.getProperty("language"))
            if (writes.size == 1) {
                entered.complete(Unit)
                check(release.await(10, TimeUnit.SECONDS))
            }
            atomicWrite(path, bytes)
        })
        try {
            settings.setLanguage("ru")
            withTimeout(5_000) { entered.await() }
            withTimeout(5_000) {
                async(Dispatchers.Default) {
                    repeat(20) { settings.setMusic(it % 2 == 0) }
                    settings.setLanguage("en")
                    settings.setSoundEffects(false)
                }.await()
            }
            assertFalse(settings.music.value)
            assertFalse(settings.soundEffects.value)
            val closing = async(start = CoroutineStart.UNDISPATCHED) { settings.finish() }
            assertFalse(closing.isCompleted, "close waits while an earlier write is in progress")
            release.countDown()
            assertTrue(withTimeout(5_000) { closing.await() })
            assertEquals(listOf("ru", "en"), writes)
            val saved = read(target)
            assertEquals("en", saved.getProperty("language"))
            assertEquals("false", saved.getProperty("music"))
            assertEquals("false", saved.getProperty("soundEffects"))
            assertEquals("kept", saved.getProperty("extra"))
        } finally {
            release.countDown()
            settings.finish()
            scratch.toFile().deleteRecursively()
        }
    }

    @Test
    fun settingTheSameValueRetriesAFailedWriteBeforeClosing() = runBlocking {
        val scratch = Files.createTempDirectory("waltz-settings-repeat-")
        val target = scratch.resolve("settings.properties")
        val first = CompletableDeferred<Unit>()
        val written = CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        val settings = DesktopSettings(target, replaceFile = { path, bytes ->
            if (attempts.incrementAndGet() == 1) {
                first.complete(Unit)
                throw IOException("simulated temporary lock")
            }
            atomicWrite(path, bytes)
            written.complete(Unit)
        })
        try {
            settings.setLanguage("ru")
            withTimeout(5_000) { first.await() }
            settings.setLanguage("ru")
            withTimeout(5_000) { written.await() }
            assertEquals("ru", read(target).getProperty("language"))
            assertTrue(settings.finish())
            assertEquals(2, attempts.get())
        } finally {
            settings.finish()
            scratch.toFile().deleteRecursively()
        }
    }

    @Test
    fun closingRetriesTheLatestFailedWrite() = runBlocking {
        val scratch = Files.createTempDirectory("waltz-settings-retry-")
        val target = scratch.resolve("settings.properties")
        val attempts = AtomicInteger()
        val settings = DesktopSettings(target, replaceFile = { path, bytes ->
            if (attempts.incrementAndGet() == 1) throw IOException("simulated temporary lock")
            atomicWrite(path, bytes)
        })
        try {
            settings.setResultsOpenAt("save", "Fall 1901 Movement")
            assertTrue(withTimeout(5_000) { settings.finish() })
            assertEquals(2, attempts.get())
            assertEquals("Fall 1901 Movement", read(target).getProperty("results.save"))
        } finally {
            settings.finish()
            scratch.toFile().deleteRecursively()
        }
    }

    @Test
    fun closingReportsPersistentFailureAndKeepsTheExistingFile() = runBlocking {
        val scratch = Files.createTempDirectory("waltz-settings-failure-")
        val target = scratch.resolve("settings.properties")
        Files.writeString(target, "language=en\n")
        val settings = DesktopSettings(target, replaceFile = { _, _ -> throw IOException("simulated disk failure") })
        try {
            settings.setLanguage("ru")
            assertFalse(withTimeout(5_000) { settings.finish() })
            assertEquals("en", read(target).getProperty("language"))
        } finally {
            settings.finish()
            scratch.toFile().deleteRecursively()
        }
    }

    private fun read(path: Path): Properties = Properties().apply {
        Files.newInputStream(path).use { load(it) }
    }
}
