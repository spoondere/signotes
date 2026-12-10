package app.signotes.model

import app.signotes.data.NotebookEntity
import app.signotes.data.PageEntity
import app.signotes.platform.Platform
import kotlin.random.Random

/** Internal IDs (stored, used for links and sync): 32 hex characters. */
fun newId(): String {
    val bytes = Random.nextBytes(16)
    return bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
}

const val LOOSE_CODE = "XX"

/**
 * Page IDs shown to people: CODE-YYMMDDNNNN, e.g. CW-2612050003.
 * YYMMDD is the page date; NNNN is the page's position in its notebook when pages are
 * sorted by date then creation time. Computed, never stored, so it follows moves and renames.
 */
object PageIds {
    fun compute(pages: List<PageEntity>, notebooks: List<NotebookEntity>): Map<String, String> {
        val codes = notebooks.associate { it.id to it.code }
        val out = HashMap<String, String>(pages.size)
        pages.groupBy { it.notebookId?.takeIf { id -> codes.containsKey(id) } }.forEach { (nbId, list) ->
            val code = nbId?.let { codes[it] } ?: LOOSE_CODE
            list.sortedWith(compareBy<PageEntity> { it.pageDate }.thenBy { it.createdAt })
                .forEachIndexed { i, p -> out[p.id] = "$code-${yymmdd(p.pageDate)}${(i + 1).toString().padStart(4, '0')}" }
        }
        return out
    }

    fun yymmdd(epochMillis: Long): String {
        val f = Platform.localFields(epochMillis)
        return (f[0] % 100).pad2() + f[1].pad2() + f[2].pad2()
    }
}

/** Valid notebook code: two letters or digits, not XX. */
fun normaliseCode(raw: String): String = raw.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(2)

/** Suggests a code from a name: initials, then first two letters, then a free pair. */
fun suggestCode(name: String, taken: Set<String>): String {
    val words = name.uppercase().split(' ', '-', '_').map { w -> w.filter { it in 'A'..'Z' || it in '0'..'9' } }.filter { it.isNotEmpty() }
    val tries = buildList {
        if (words.size >= 2) add("${words[0][0]}${words[1][0]}")
        words.firstOrNull()?.takeIf { it.length >= 2 }?.let { add(it.take(2)) }
        for (a in 'A'..'Z') for (b in 'A'..'Z') add("$a$b")
    }
    return tries.first { it.length == 2 && it != LOOSE_CODE && it !in taken }
}

fun Int.pad2(): String = toString().padStart(2, '0')

/** dd.MM.yy, as in the prototype's tiles. */
fun dotDate(epochMillis: Long): String {
    val f = Platform.localFields(epochMillis)
    return "${f[2].pad2()}.${f[1].pad2()}.${(f[0] % 100).pad2()}"
}

/** dd.MM.yy HH:mm */
fun dotDateTime(epochMillis: Long): String {
    val f = Platform.localFields(epochMillis)
    return "${dotDate(epochMillis)} ${f[3].pad2()}:${f[4].pad2()}"
}

/** Parses "dd.MM.yy HH:mm" or "dd.MM.yy" back to a timestamp; null if it doesn't parse. */
fun parseDotDateTime(text: String): Long? {
    val m = Regex("""^\s*(\d{1,2})\.(\d{1,2})\.(\d{2,4})(?:\s+(\d{1,2}):(\d{2}))?\s*$""").find(text) ?: return null
    val (d, mo, y, h, mi) = m.destructured
    val year = y.toInt().let { if (it < 100) 2000 + it else it }
    val month = mo.toInt()
    val day = d.toInt()
    val hour = h.ifEmpty { "9" }.toInt()
    val minute = mi.ifEmpty { "0" }.toInt()
    if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59) return null
    return Platform.epochFromLocal(year, month, day, hour, minute)
}
