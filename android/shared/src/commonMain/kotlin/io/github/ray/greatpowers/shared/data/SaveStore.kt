package io.github.ray.greatpowers.shared.data

import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.SaveDto
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Raised when a saved-game file cannot be read. The message follows the `<code>: <detail>` shape. */
class SaveException(message: String) : Exception(message)

/** One entry of `saves/index.json`. All fields but [saveId] default, so hand-written entries still parse. */
@Serializable
data class SaveIndexEntry(
    val saveId: String,
    val variant: String = "",
    val human: String = "",
    val phase: PhaseDto? = null,
    /** Canonical English phase label, e.g. "Spring 1901 Movement" (screens format [phase] in the UI language). */
    val phaseLabel: String = "",
    /** ISO-8601 UTC instant of the last write, e.g. "2026-11-04T18:30:00Z". */
    val updatedAt: String = "",
)

@Serializable
data class SaveIndexFile(val saves: List<SaveIndexEntry> = emptyList())

/** One row of the Saved games screen: the index entry plus whether the file is readable. */
data class SavedGame(
    val entry: SaveIndexEntry,
    val damaged: Boolean = false,
)

/** A save file found in the saves directory: [content] is null when the file could not be read. */
data class SaveFileRef(val saveId: String, val content: String?)

/** Storage of the saved games (architecture §9). Android backs it with `filesDir/saves/`. */
interface SaveStore {
    /** A fresh id for a new game; unique for the life of that game and never the core `gameId`. */
    fun newSaveId(): String

    /**
     * Writes [saveJson] as the save of [saveId] and updates the index entry (variant, human,
     * phase, updated time) from it. The write is atomic: a killed process leaves the old file.
     */
    suspend fun write(saveId: String, saveJson: String)

    /** The save JSON of [saveId]. Throws [SaveException] when the file is missing. */
    suspend fun read(saveId: String): String

    /**
     * Every saved game: the index entries plus save files without an entry (a lost index write
     * must not hide a game). Files that are missing or unparseable are listed as damaged.
     */
    suspend fun list(): List<SavedGame>

    /** Deletes the save file of [saveId] and its index entry. */
    suspend fun delete(saveId: String)
}

/** Tolerant JSON: a pushed save of a newer format must still decode far enough to be listed. */
private val SaveJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/** Decodes a save JSON, or null when it is not a readable save (the row is then damaged). */
fun parseSaveJson(raw: String): SaveDto? =
    try {
        SaveJson.decodeFromString(SaveDto.serializer(), raw)
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

/** Parses `saves/index.json`; a damaged index yields no entries (save files are still listed). */
fun parseSaveIndex(raw: String?): List<SaveIndexEntry> =
    raw?.let {
        try {
            SaveJson.decodeFromString(SaveIndexFile.serializer(), it).saves
        } catch (e: SerializationException) {
            emptyList()
        } catch (e: IllegalArgumentException) {
            emptyList()
        }
    }.orEmpty()

/** Canonical English label of a phase, e.g. "Spring 1901 Movement" (the index's phaseLabel field). */
fun englishPhaseLabel(phase: PhaseDto): String = "${phase.season} ${phase.year} ${phase.type}"

/**
 * Builds the Saved games rows from the raw index JSON and the save files in the directory.
 * Index entries whose file is missing or unparseable are damaged; save files without an index
 * entry (a lost index write) are listed from their own content. Most recent first.
 */
fun buildSaveRows(indexJson: String?, files: List<SaveFileRef>): List<SavedGame> {
    val byId = files.associateBy { it.saveId }
    val rows = ArrayList<SavedGame>()
    val indexed = mutableSetOf<String>()
    for (entry in parseSaveIndex(indexJson)) {
        indexed += entry.saveId
        val content = byId[entry.saveId]?.content
        rows += SavedGame(entry, damaged = content == null || parseSaveJson(content) == null)
    }
    for (file in files) {
        if (file.saveId in indexed) continue
        val parsed = file.content?.let(::parseSaveJson)
        val entry = if (parsed != null) {
            SaveIndexEntry(
                saveId = file.saveId,
                variant = parsed.variant,
                human = parsed.human,
                phase = parsed.phase,
                phaseLabel = englishPhaseLabel(parsed.phase),
            )
        } else {
            SaveIndexEntry(saveId = file.saveId)
        }
        rows += SavedGame(entry, damaged = parsed == null)
    }
    return rows.sortedWith(compareByDescending<SavedGame> { it.entry.updatedAt }.thenBy { it.entry.saveId })
}

/**
 * The stored UTC instant in the device time zone as "dd.MM.yyyy HH:mm" ("2026-11-04T18:30:00Z" →
 * "04.11.2026 21:30" in Moscow). [zoneId] null means the device zone. Anything that does not
 * match the ISO shape is shown as it is.
 */
fun formatSaveTime(iso: String, zoneId: String? = null): String {
    val m = Regex("""^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?(?:\.\d+)?Z$""").find(iso) ?: return iso
    val (y, mo, d, h, mi) = m.destructured
    return localTimeLabel(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), zoneId)
}

/** The UTC minute given as fields, shown in [zoneId] (null: the device zone) as "dd.MM.yyyy HH:mm". */
internal expect fun localTimeLabel(year: Int, month: Int, day: Int, hour: Int, minute: Int, zoneId: String?): String

/** Builds a complete index entry for a freshly written save file. */
fun saveIndexEntry(saveId: String, saveJson: String, updatedAt: String): SaveIndexEntry {
    val save = parseSaveJson(saveJson)
    return SaveIndexEntry(
        saveId = saveId,
        variant = save?.variant.orEmpty(),
        human = save?.human.orEmpty(),
        phase = save?.phase,
        phaseLabel = save?.phase?.let(::englishPhaseLabel).orEmpty(),
        updatedAt = updatedAt,
    )
}

/** Encodes index entries for `saves/index.json`. */
fun encodeSaveIndex(entries: List<SaveIndexEntry>): String =
    SaveJson.encodeToString(SaveIndexFile.serializer(), SaveIndexFile(entries))
