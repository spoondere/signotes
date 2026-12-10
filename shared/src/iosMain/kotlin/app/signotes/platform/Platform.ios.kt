@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.signotes.platform

import androidx.room3.Room
import androidx.room3.RoomDatabase
import app.signotes.data.SignotesDb
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSCalendarUnitMonth
import platform.Foundation.NSCalendarUnitYear
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDateComponents
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.posix.memcpy

actual object Platform {
    actual val name: String = "iOS"

    actual fun dataDir(): String {
        val base = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String ?: error("No Application Support folder")
        val dir = "$base/Signotes"
        makeDirs(dir)
        return dir
    }

    actual fun readBytes(path: String): ByteArray? {
        val data = NSData.dataWithContentsOfFile(path) ?: return null
        val size = data.length.toInt()
        if (size == 0) return ByteArray(0)
        val out = ByteArray(size)
        out.usePinned { pinned -> memcpy(pinned.addressOf(0), data.bytes, data.length) }
        return out
    }

    actual fun writeBytesAtomic(path: String, bytes: ByteArray) {
        val parent = path.substringBeforeLast('/', "")
        if (parent.isNotEmpty()) makeDirs(parent)
        val data = if (bytes.isEmpty()) NSData() else bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
        }
        if (!data.writeToFile(path, atomically = true)) error("Could not save $path")
    }

    actual fun deleteFile(path: String) {
        NSFileManager.defaultManager.removeItemAtPath(path, null)
    }

    actual fun makeDirs(path: String) {
        NSFileManager.defaultManager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
    }

    actual fun listDir(path: String): List<String> =
        NSFileManager.defaultManager.contentsOfDirectoryAtPath(path, null)?.mapNotNull { it as? String } ?: emptyList()

    actual fun nowMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

    actual fun localFields(epochMillis: Long): IntArray {
        val date = NSDate.dateWithTimeIntervalSince1970(epochMillis / 1000.0)
        val units = NSCalendarUnitYear or NSCalendarUnitMonth or NSCalendarUnitDay or NSCalendarUnitHour or NSCalendarUnitMinute
        val c = NSCalendar.currentCalendar.components(units, fromDate = date)
        return intArrayOf(c.year.toInt(), c.month.toInt(), c.day.toInt(), c.hour.toInt(), c.minute.toInt())
    }

    actual fun epochFromLocal(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
        val c = NSDateComponents()
        c.year = year.toLong()
        c.month = month.toLong()
        c.day = day.toLong()
        c.hour = hour.toLong()
        c.minute = minute.toLong()
        val date = NSCalendar.currentCalendar.dateFromComponents(c) ?: return nowMillis()
        return (date.timeIntervalSince1970 * 1000.0).toLong()
    }

    actual fun databaseBuilder(dbFile: String?): RoomDatabase.Builder<SignotesDb> =
        Room.databaseBuilder<SignotesDb>(name = dbFile ?: (dataDir() + "/signotes.db"))
}
