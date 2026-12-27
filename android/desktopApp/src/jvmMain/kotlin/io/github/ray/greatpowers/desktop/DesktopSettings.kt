package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.shared.ui.AppSettings
import io.github.ray.greatpowers.shared.ui.MapLabelLanguage
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.TextSize
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel

internal class DesktopSettings(
    private val file: Path,
    override val audioAvailable: Boolean = false,
    private val live: AppSettings = MemoryAppSettings(),
    private val replaceFile: (Path, ByteArray) -> Unit = ::atomicWrite,
) : AppSettings by live {
    private val values = runCatching {
        Properties().apply { Files.newInputStream(file).use { load(it) } }
    }.getOrDefault(Properties())
    private var acceptingChanges = true
    private var revision = 0L
    private var savedRevision = 0L
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private val writer = CoroutineScope(Dispatchers.IO).async(start = CoroutineStart.LAZY) {
        for (change in changes) persist()
        persist()
    }

    init {
        live.setAnimation(flag("animation", true))
        live.setMusic(flag("music", true))
        live.setSoundEffects(flag("soundEffects", true))
        live.setColorBlind(flag("colorBlind", false))
        live.setTextSize(TextSize.fromId(values.getProperty("textSize")))
        live.setMapLabelLanguage(MapLabelLanguage.fromId(values.getProperty("mapLabelLanguage")))
        live.setOrderLabels(flag("orderLabels", true))
        live.setLeftHanded(flag("leftHanded", false))
        live.setReliefNear(flag("reliefNear", false))
    }

    val language: String? get() = values.getProperty("language")?.takeIf { it == "ru" || it == "en" }

    fun setLanguage(tag: String) = write("language", tag)

    override fun setAnimation(on: Boolean) = write("animation", on.toString()) {
        live.setAnimation(on)
    }

    override fun setMusic(on: Boolean) = write("music", on.toString()) {
        live.setMusic(on)
    }

    override fun setSoundEffects(on: Boolean) = write("soundEffects", on.toString()) {
        live.setSoundEffects(on)
    }

    override fun setColorBlind(on: Boolean) = write("colorBlind", on.toString()) {
        live.setColorBlind(on)
    }

    override fun setTextSize(size: TextSize) = write("textSize", size.id) {
        live.setTextSize(size)
    }

    override fun setMapLabelLanguage(language: MapLabelLanguage) = write("mapLabelLanguage", language.id) {
        live.setMapLabelLanguage(language)
    }

    override fun setOrderLabels(on: Boolean) = write("orderLabels", on.toString()) {
        live.setOrderLabels(on)
    }

    override fun setLeftHanded(on: Boolean) = write("leftHanded", on.toString()) {
        live.setLeftHanded(on)
    }

    override fun setReliefNear(on: Boolean) = write("reliefNear", on.toString()) {
        live.setReliefNear(on)
    }

    override fun resultsOpenAt(saveId: String): String? = values.getProperty("results.$saveId")

    override fun setResultsOpenAt(saveId: String, phase: String?) = write("results.$saveId", phase)

    private fun flag(key: String, default: Boolean): Boolean =
        values.getProperty(key)?.toBooleanStrictOrNull() ?: default

    @Synchronized
    private fun write(key: String, value: String?, update: () -> Unit = {}) {
        if (!acceptingChanges) return
        if (values.getProperty(key) != value) {
            if (value == null) values.remove(key) else values.setProperty(key, value)
            revision++
        }
        if (revision != savedRevision) {
            changes.trySend(Unit)
            writer.start()
        }
        update()
    }

    private fun persist(): Boolean {
        val (snapshot, latest) = synchronized(this) {
            if (revision == savedRevision) return true
            Properties().apply { putAll(this@DesktopSettings.values) } to revision
        }
        return runCatching {
            val bytes = ByteArrayOutputStream().also { snapshot.store(it, null) }.toByteArray()
            replaceFile(file, bytes)
        }.isSuccess.also { if (it) synchronized(this) { savedRevision = latest } }
    }

    /** Drain the queued snapshot and retry the newest one if its last write failed. */
    suspend fun finish(): Boolean {
        synchronized(this) {
            acceptingChanges = false
            changes.close()
        }
        return writer.await()
    }
}
