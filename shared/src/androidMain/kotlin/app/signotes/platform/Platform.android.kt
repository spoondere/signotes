package app.signotes.platform

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase
import app.signotes.data.SignotesDb
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Holds the application context. MainActivity calls [init] before showing the UI. */
object AndroidPlatform {
    lateinit var context: Context
        private set

    private var activityRef: java.lang.ref.WeakReference<android.app.Activity>? = null

    /** The visible activity, for system prompts such as the fingerprint dialog. */
    val activity: android.app.Activity? get() = activityRef?.get()

    fun init(ctx: Context) {
        context = ctx.applicationContext
        if (ctx is android.app.Activity) activityRef = java.lang.ref.WeakReference(ctx)
    }
}

actual object Platform {
    actual val name: String = "Android"

    actual fun dataDir(): String = File(AndroidPlatform.context.filesDir, "signotes").apply { mkdirs() }.absolutePath

    actual fun readBytes(path: String): ByteArray? = File(path).takeIf { it.isFile }?.readBytes()

    actual fun writeBytesAtomic(path: String, bytes: ByteArray) {
        val target = File(path)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) error("Could not save ${target.name}")
        }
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

    actual fun databaseBuilder(dbFile: String?): RoomDatabase.Builder<SignotesDb> {
        val ctx = AndroidPlatform.context
        val path = dbFile ?: ctx.getDatabasePath("signotes.db").absolutePath
        return Room.databaseBuilder<SignotesDb>(context = ctx, name = path)
    }
}
