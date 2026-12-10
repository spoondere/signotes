package app.signotes.data

import app.signotes.model.newId
import app.signotes.platform.Platform
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The first constellation: the library as it was before constellations existed. */
const val MAIN_CONSTELLATION = "main"

/**
 * A constellation: a self-contained map with its own database and files, loaded and unloaded as a
 * whole. Listed in the registry (constellations.json, here and in OneDrive).
 */
@Serializable
data class Constellation(
    val id: String,
    /** 4 characters, A–Z / 0–9, unique. Prefixes page IDs that leave the app: WORK·CW-2612050003. */
    val code: String,
    val name: String,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
    /**
     * Kept current by whichever device has it loaded, so the picker can show them unloaded. They have
     * their own time ([countsAt]), so a count update never undoes a rename made on another device.
     */
    val notebookCount: Int = 0,
    val pageCount: Int = 0,
    val countsAt: Long = 0,
    /**
     * Private as a whole: every page in it is encrypted, and while locked the picker and tabs show only
     * its code and name. Notebooks and pages keep their own flags as well.
     */
    val isPrivate: Boolean = false,
    /** Local only (not a reason to sync): when it was last opened on this device. */
    val lastOpened: Long = 0,
) {
    val isMain: Boolean get() = id == MAIN_CONSTELLATION

    /** Its files on this device. Main keeps the original data folder, so nothing moves. */
    val localRoot: String get() = if (isMain) Platform.dataDir() else "${Platform.dataDir()}/constellations/$id"

    /** Its database file; null = the original database location (Main). */
    val dbFile: String? get() = if (isMain) null else "$localRoot/signotes.db"

    /** Its folder in OneDrive under /Signotes; empty = the Signotes folder itself (Main). */
    val remoteDir: List<String> get() = if (isMain) emptyList() else listOf("constellations", id)

    /** Its sync state (delta link, what was agreed). The account itself stays in <data>/sync. */
    val syncDir: String get() = "$localRoot/sync"
}

@Serializable
data class ConstellationRegistry(val constellations: List<Constellation> = emptyList())

/** A valid constellation code: 4 characters, A–Z and 0–9. */
fun validConstellationCode(code: String): Boolean = code.length == 4 && code.all { it in 'A'..'Z' || it in '0'..'9' }

/** A free 4-character code built from [name] (letters first, then digits). */
fun suggestConstellationCode(name: String, taken: Set<String>): String {
    val letters = name.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
    val base = (letters + "XXXX").take(4)
    if (base !in taken) return base
    for (n in 1..999) {
        val digits = n.toString()
        val c = base.take(4 - digits.length) + digits
        if (c !in taken) return c
    }
    return newId().uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(4)
}

/**
 * The registry on this device: <data>/constellations.json. Always holds Main. OneDrive has its own
 * copy (/Signotes/constellations.json), merged per entry by [Constellation.updatedAt].
 */
object ConstellationStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val path get() = Platform.dataDir() + "/constellations.json"

    fun load(): List<Constellation> {
        val list = try {
            Platform.readBytes(path)?.decodeToString()?.let { json.decodeFromString(ConstellationRegistry.serializer(), it).constellations }
        } catch (_: Exception) { null } ?: emptyList()
        return if (list.any { it.isMain }) list
        else listOf(Constellation(MAIN_CONSTELLATION, "MAIN", "Main", createdAt = 0, updatedAt = 0)) + list
    }

    fun save(list: List<Constellation>) {
        try {
            Platform.writeBytesAtomic(path, encode(list))
        } catch (_: Exception) {
        }
    }

    /** The registry as stored in OneDrive (without this device's last-opened times). */
    fun encode(list: List<Constellation>): ByteArray =
        json.encodeToString(ConstellationRegistry.serializer(), ConstellationRegistry(list)).encodeToByteArray()

    fun encodeShared(list: List<Constellation>): ByteArray =
        encode(list.sortedBy { it.id }.map { it.copy(lastOpened = 0) })

    fun decode(bytes: ByteArray): List<Constellation>? = try {
        json.decodeFromString(ConstellationRegistry.serializer(), bytes.decodeToString()).constellations
    } catch (_: Exception) { null }

    /**
     * Merges OneDrive's registry into this device's: per entry, the newer [Constellation.updatedAt] wins
     * for name, code and deletion, the newer [Constellation.countsAt] for counts; last-opened stays local.
     */
    fun merge(local: List<Constellation>, remote: List<Constellation>): List<Constellation> {
        val byId = LinkedHashMap<String, Constellation>()
        local.forEach { byId[it.id] = it }
        for (r in remote) {
            val l = byId[r.id]
            if (l == null) { byId[r.id] = r.copy(lastOpened = 0); continue }
            val base = if (r.updatedAt > l.updatedAt) r else l
            val counts = if (r.countsAt > l.countsAt) r else l
            byId[r.id] = base.copy(
                notebookCount = counts.notebookCount, pageCount = counts.pageCount, countsAt = counts.countsAt,
                lastOpened = l.lastOpened,
            )
        }
        // Codes must stay unique: a later clash (two devices picked the same code) gets a new code.
        val out = ArrayList<Constellation>()
        val taken = HashSet<String>()
        for (c in byId.values.sortedBy { it.createdAt }) {
            if (c.deleted) { out += c; continue }
            if (c.code in taken) {
                val code = suggestConstellationCode(c.name, taken)
                out += c.copy(code = code, updatedAt = Platform.nowMillis())
                taken += code
            } else { out += c; taken += c.code }
        }
        return out
    }
}
