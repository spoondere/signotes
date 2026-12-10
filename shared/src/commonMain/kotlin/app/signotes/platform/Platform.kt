package app.signotes.platform

import androidx.room3.RoomDatabase
import app.signotes.data.SignotesDb

/** Everything the shared code needs from the operating system. Each target supplies its own version. */
expect object Platform {
    /** Short name, e.g. "Android", "iOS", "Desktop". */
    val name: String

    /** Folder where Signotes keeps its database, ink files and settings. */
    fun dataDir(): String

    fun readBytes(path: String): ByteArray?

    /** Writes to a temporary file then renames it, so a crash never leaves half a file. */
    fun writeBytesAtomic(path: String, bytes: ByteArray)

    fun deleteFile(path: String)

    fun makeDirs(path: String)

    /** Names of the entries in a folder (empty if it doesn't exist). */
    fun listDir(path: String): List<String>

    fun nowMillis(): Long

    /** Local calendar fields for a timestamp: [year, month 1-12, day, hour, minute]. */
    fun localFields(epochMillis: Long): IntArray

    /** Local timestamp for the given calendar fields (inverse of [localFields]). */
    fun epochFromLocal(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long

    /**
     * Room builder for a database file. [dbFile] null = the original library's database (where it has
     * always been, so existing installs keep it); otherwise an absolute path (other constellations).
     */
    fun databaseBuilder(dbFile: String?): RoomDatabase.Builder<SignotesDb>
}
