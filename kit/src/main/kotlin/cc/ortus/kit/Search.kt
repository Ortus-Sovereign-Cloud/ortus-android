package cc.ortus.kit

import java.net.URLDecoder

/** Where a search result opens in the app (the web follows the result's path). */
sealed class HitTarget {
    data class Thread(val id: String) : HitTarget()
    /** A chat room (the app looks it up: an end-to-end room stays locked). */
    data class Room(val id: String) : HitTarget()
    data class Folder(val id: String) : HitTarget()
    data class File(val id: String) : HitTarget()
    data class Doc(val id: String) : HitTarget()
    /** An event: the calendar on its day. */
    data class Day(val at: Long) : HitTarget()
    /** Approvals at one's turn (a review's notification, a signature waiting). */
    data object Approvals : HitTarget()
    /** A kind the app has no screen for (people, tasks, records, …): the web page. */
    data class Web(val path: String) : HitTarget()
}

/** The result's page, as the web's search takes it: its path, else its app's. */
val SearchHit.path: String
    get() = meta?.path?.takeIf { it.startsWith("/") && !it.startsWith("//") && '\\' !in it } ?: "/$app"

/** The web's result → page mapping, read back into the app's screens. */
fun SearchHit.target(): HitTarget = targetOf(path, meta?.start)

/**
 * Where a web path (a search result's, a notification's, a Today item's)
 * opens in the app: one of its screens, or else the web page itself (only
 * a path on the installation, never another site). `start`: an event's,
 * which a search result carries.
 */
fun targetOf(path: String, start: Long? = null): HitTarget {
    val p = path.takeIf { it.startsWith("/") && !it.startsWith("//") && '\\' !in it } ?: "/"
    val app = p.drop(1).substringBefore('?').substringBefore('#').substringBefore('/')
    val query = p.substringAfter('?', "").substringBefore('#').split('&').filter { it.isNotEmpty() }.associate {
        decode(it.substringBefore('=')) to decode(it.substringAfter('=', ""))
    }
    fun q(name: String) = query[name]?.takeIf { it.isNotEmpty() }
    return when (app) {
        "mail" -> q("thread")?.let { HitTarget.Thread(it) }
        "chat" -> q("room")?.let { HitTarget.Room(it) }
        "drive" -> q("folder")?.let { HitTarget.Folder(it) } ?: q("file")?.let { HitTarget.File(it) }
        "docs" -> q("doc")?.let { HitTarget.Doc(it) } ?: q("review")?.let { HitTarget.Approvals }
        "approvals" -> HitTarget.Approvals
        "calendar" -> start?.let { HitTarget.Day(it) }
        else -> null
    } ?: HitTarget.Web(p)
}

private fun decode(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

/** The results, and the words the installation searched for (to highlight them). */
@kotlinx.serialization.Serializable
data class SearchAnswer(val results: List<SearchHit> = emptyList(), val words: List<String>? = null)

suspend fun Client.find(words: String): SearchAnswer = call("GET", "/search?q=" + java.net.URLEncoder.encode(words, "UTF-8"))

/** Search's chips: everything, or one kind, by the app that found it. */
enum class SearchKind(val apps: Set<String>?) {
    All(null), People(setOf("people")), Files(setOf("drive", "docs")), Mail(setOf("mail")), Rooms(setOf("chat"));

    val id: String get() = name.lowercase()

    fun admits(hit: SearchHit): Boolean = apps?.contains(hit.app) ?: true

    /**
     * The results of this kind in groups, in the order the boards show
     * them (rooms, files, people, mail, then the others' own), each group
     * keeping the installation's order.
     */
    fun grouped(hits: List<SearchHit>): List<Pair<String, List<SearchHit>>> {
        val groups = linkedMapOf<String, MutableList<SearchHit>>()
        for (h in hits) if (admits(h)) groups.getOrPut(group(h)) { mutableListOf() }.add(h)
        val order = listOf("rooms", "files", "people", "mail")
        return (order.filter { it in groups } + groups.keys.filter { it !in order }).map { it to groups.getValue(it) }
    }

    companion object {
        /** The group a result is shown in. */
        fun group(hit: SearchHit): String = when (hit.app) {
            "chat" -> "rooms"
            "drive", "docs" -> "files"
            "people" -> "people"
            "mail" -> "mail"
            else -> hit.app
        }
    }
}

/** Where the words searched for are in a text (ignoring case and accents), in order and not overlapping. */
object Highlight {
    /** Each character's folded form (lower case, no accents), and where it came from. */
    private fun fold(text: String): Pair<String, IntArray> {
        val out = StringBuilder()
        val from = ArrayList<Int>()
        text.forEachIndexed { i, c ->
            val f = java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)
                .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.lowercase()
            for (x in f) { out.append(x); from.add(i) }
        }
        return out.toString() to from.toIntArray()
    }

    /** The ranges (start until end) of the words in the text. */
    fun ranges(text: String, words: List<String>): List<IntRange> {
        val (folded, from) = fold(text)
        val found = mutableListOf<IntRange>()
        for (word in words) {
            val w = fold(word).first
            if (w.isEmpty()) continue
            var at = folded.indexOf(w)
            while (at >= 0) {
                found += from[at] until from[at + w.length - 1] + 1
                at = folded.indexOf(w, at + w.length)
            }
        }
        val merged = mutableListOf<IntRange>()
        for (r in found.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) merged[merged.size - 1] = last.first..maxOf(last.last, r.last)
            else merged += r
        }
        return merged
    }

    /** The words of a search as typed (for an installation that does not say which it used). */
    fun words(typed: String): List<String> = typed.split(Regex("\\s+")).filter { it.isNotEmpty() && ':' !in it }
}

/** Searches made on this phone, newest first, at most eight; kept in a file on the phone only. */
class RecentSearches(private val file: java.io.File) {
    companion object {
        const val MOST = 8

        fun adding(words: String, list: List<String>): List<String> {
            val w = words.trim()
            if (w.isEmpty()) return list
            return (listOf(w) + list.filter { !it.equals(w, ignoreCase = true) }).take(MOST)
        }
    }

    private val serializer = kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>())

    @Synchronized fun load(): List<String> = runCatching { json.decodeFromString(serializer, file.readText()).take(MOST) }.getOrDefault(emptyList())

    @Synchronized fun add(words: String): List<String> {
        val list = adding(words, load())
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = java.io.File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(serializer, list))
            tmp.renameTo(file)
        }
        return list
    }

    @Synchronized fun clear() { file.delete() }
}
