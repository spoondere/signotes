package app.signotes.platform

import androidx.room3.Room
import androidx.room3.RoomDatabase
import app.signotes.data.SignotesDb
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

actual object Platform {
    actual val name: String = "Desktop"

    /** Windows: %APPDATA%\Signotes · macOS: ~/Library/Application Support/Signotes · Linux: ~/.local/share/signotes */
    actual fun dataDir(): String {
        val os = System.getProperty("os.name").lowercase()
        val home = System.getProperty("user.home")
        val dir = when {
            os.contains("win") -> File(System.getenv("APPDATA") ?: home, "Signotes")
            os.contains("mac") -> File(home, "Library/Application Support/Signotes")
            else -> File(System.getenv("XDG_DATA_HOME") ?: "$home/.local/share", "signotes")
        }
        dir.mkdirs()
        return dir.absolutePath
    }

    actual fun readBytes(path: String): ByteArray? = File(path).takeIf { it.isFile }?.readBytes()

    actual fun writeBytesAtomic(path: String, bytes: ByteArray) {
        val target = File(path)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    actual fun deleteFile(path: String) {
        File(path).delete()
    }

    actual fun makeDirs(path: String) {
        File(path).mkdirs()
    }

    actual fun listDir(path: String): List<String> = File(path).list()?.toList() ?: emptyList()

    actual fun nowMillis(): Long = System.currentTimeMillis()

    actual fun localFields(epochMillis: Long): IntArray {
        val t = LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault())
        return intArrayOf(t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute)
    }

    actual fun epochFromLocal(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    actual fun databaseBuilder(dbFile: String?): RoomDatabase.Builder<SignotesDb> =
        Room.databaseBuilder<SignotesDb>(name = dbFile ?: File(dataDir(), "signotes.db").absolutePath)
}
