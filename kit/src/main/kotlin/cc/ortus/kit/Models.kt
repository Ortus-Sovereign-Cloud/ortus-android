package cc.ortus.kit

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add

/** The apps switched on in this installation (`GET /apps`). */
@Serializable data class AppsOn(val apps: List<AppOn> = emptyList()) { val ids: Set<String> get() = apps.map { it.id }.toSet() }
@Serializable data class AppOn(val id: String)
@Serializable data class Me(val id: String, val email: String, val name: String, val role: String, val session_token: String? = null)
@Serializable data class CreationOptions(val challenge: String, val rp: Rp) { @Serializable data class Rp(val id: String? = null) }
@Serializable data class RequestOptions(val challenge: String, val rpId: String? = null)

@Serializable data class Room(val id: String, val name: String, val kind: String, val topic: String? = null, val unread: Int? = null, val federated: Boolean? = null, val with: List<String>? = null, val encrypted: Boolean? = null, val state: String? = null)
@Serializable data class Person(val name: String, val email: String? = null)
/** `me` is the person's Matrix id, `@{user}:{serverName}` (end-to-end rooms need it). */
@Serializable data class Rooms(val rooms: List<Room>, val people: Map<String, Person> = emptyMap(), val me: String? = null) {
    fun title(r: Room): String = when {
        r.kind == "direct" -> r.with?.firstOrNull()?.let { people[it]?.name ?: it } ?: r.name
        r.kind == "channel" -> "# ${r.name}"
        else -> r.name
    }
}
/** In an end-to-end room `text` is empty and `sealed` holds the message for the phone's keys. */
@Serializable data class ChatMessage(val id: String, val sender: String, val text: String, val at: Long, val thread: String? = null, val deleted: Boolean? = null, val sealed: kotlinx.serialization.json.JsonObject? = null, val replies: Int? = null,
    /** A Drive file it carries. */
    val file: ChatFile? = null) {
    /** The words to show: none when they only repeat the file's name (a file sent without words). */
    val shownText: String get() = file?.let { if (it.name == text) "" else text } ?: text
    /** The message as the end-to-end library opens it: id, sender, thread and sealed. */
    fun sealedJson(): String = buildJsonObject {
        put("id", id)
        put("sender", sender)
        thread?.let { put("thread", it) }
        sealed?.let { put("sealed", it) }
    }.toString()
}
/** A Drive file in a message, by its id (a picture shows its thumbnail). */
@Serializable data class ChatFile(val id: String, val name: String, val mime: String? = null) {
    val isImage: Boolean get() = mime?.startsWith("image/") == true
    /** What its kind is called on its badge ("PDF", "XLSX"). */
    val badge: String get() = name.substringAfterLast('.', "").take(4).uppercase()
}

/** A room with its members (GET /chat/rooms/:room). */
@Serializable data class RoomDetail(val id: String? = null, val members: List<Member>? = null, val encrypted: Boolean? = null) {
    @Serializable data class Member(val id: String, val state: String? = null, val role: String? = null)
    /** The people in it: those who joined (all, if none say so). */
    val people: Int get() {
        val all = members.orEmpty()
        val joined = all.count { it.state == "join" }
        return if (joined == 0) all.size else joined
    }
}

/** Where a day starts among messages in time order. */
object ChatDays {
    /** The indexes of the first message of each day. */
    fun starts(times: List<Long>, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Set<Int> {
        fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        return times.indices.filter { i -> i == 0 || day(times[i]) != day(times[i - 1]) }.toSet()
    }
}

@Serializable data class Messages(val messages: List<ChatMessage>, val people: Map<String, Person> = emptyMap())

/**
 * A person's name by their Matrix id (`@user:server`, as the end-to-end
 * library names them) or their bare id; null when unknown.
 */
fun Map<String, Person>.nameOf(user: String): String? {
    get(user)?.let { return it.name }
    val bare = user.removePrefix("@")
    get(bare)?.let { return it.name }
    return bare.substringBefore(':', "").takeIf { it.isNotEmpty() }?.let { get(it)?.name }
}

/**
 * Who a verification is with, as its sheet says it: another person (by
 * name when known, always by id) or the person themself, on which device
 * (null until the library knows it).
 */
data class VerificationParty(val name: String?, val user: String, val device: String?, val isMe: Boolean) {
    companion object {
        fun of(user: String, device: String?, me: String?, people: Map<String, Person>): VerificationParty {
            val isMe = me != null && me.removePrefix("@") == user.removePrefix("@")
            return VerificationParty(if (isMe) null else people.nameOf(user), user, device?.takeIf { it.isNotEmpty() }, isMe)
        }
    }
}

/**
 * Who set the organisation's escrow key, as recovery set-up says it (the
 * web's words): the person themself ("you"), else their name when known,
 * else their id; and whether the person verified them.
 */
data class EscrowSigner(val isMe: Boolean, val name: String, val status: Status) {
    enum class Status { You, Verified, Unverified }
    companion object {
        /** `status` as the end-to-end library says it: you, verified or unverified. */
        fun of(signer: String, status: String, me: String?, people: Map<String, Person>): EscrowSigner {
            val party = VerificationParty.of(signer, null, me, people)
            val s = when (status) { "you" -> Status.You; "verified" -> Status.Verified; else -> Status.Unverified }
            return EscrowSigner(party.isMe, party.name ?: signer, s)
        }
    }
}

@Serializable data class Attendee(val email: String = "", val name: String? = null, val answer: String? = null)
@Serializable data class Event(
    val id: String, val summary: String, val start: Long, val end: Long, val location: String? = null, val answer: String? = null, val mine: Boolean? = null,
    val allDay: Boolean? = null, val organizer: String? = null, val attendees: List<Attendee>? = null, val calendar: String? = null,
    /** meeting, focus, deadline or room (an older installation sends only `focus`). */
    val kind: String? = null,
    val focus: Boolean? = null,
    /** Where its call is joined ("/calls?room=…"), if it has one. */
    val call: String? = null,
) {
    val waiting get() = mine != true && answer == "NEEDS-ACTION"
    /** Its kind, for its colour: meeting unless it says otherwise. */
    val kindName: String get() = kind?.takeIf { it in KINDS } ?: if (focus == true) "focus" else "meeting"
    /** The room of its call. */
    val callRoom: String? get() = Push.callRoom(call)
    /** How many people: those invited, and the organiser. */
    val people: Int get() = (attendees.orEmpty().map { it.email.lowercase() } + listOfNotNull(organizer?.takeIf { it.isNotEmpty() }?.lowercase())).filter { it.isNotEmpty() }.toSet().size
    /** Over by `now`. */
    fun done(now: Long): Boolean = end <= now

    companion object {
        val KINDS = listOf("meeting", "focus", "deadline", "room")
    }
}

/** A day at a glance: its meetings, and the focus time still ahead (ms). */
data class DaySummary(val meetings: Int, val focusLeft: Long) {
    companion object {
        fun of(events: List<Event>, now: Long): DaySummary = DaySummary(
            events.count { it.kindName == "meeting" && it.allDay != true },
            events.filter { it.kindName == "focus" && it.allDay != true }.sumOf { maxOf(0L, it.end - maxOf(it.start, now)) },
        )

        /** Where the Now line goes among events in time order: before the first that has not started. */
        fun nowIndex(events: List<Event>, now: Long): Int = events.indexOfFirst { it.start > now }.let { if (it < 0) events.size else it }
    }
}

@Serializable data class Events(val events: List<Event>)

@Serializable data class DriveItem(val id: String, val name: String, val kind: String, val size: Long? = null, val mime: String? = null, val modifiedAt: Long? = null, val label: String? = null) {
    val isFolder: Boolean get() = kind == "folder"
}
@Serializable data class Folder(val items: List<DriveItem>)
@Serializable data class Shares(val people: List<Holder>? = null, val outside: List<Holder>? = null, val link: Link? = null) {
    @Serializable data class Holder(val share: String? = null, val email: String? = null, val name: String? = null, val role: String? = null)
    @Serializable data class Link(val url: String? = null, val expiresAt: Long? = null)
}

@Serializable data class ReviewStep(val n: Int, val title: String? = null, val kind: String? = null, val state: String)
@Serializable data class Review(val id: String, val doc: String, val name: String? = null, val state: String, val steps: List<ReviewStep>) {
    val current get() = steps.firstOrNull { it.state == "current" }
    val signs get() = current?.kind == "sign"
}
@Serializable data class Waiting(val waiting: List<Review>)
@Serializable data class WorkTask(val id: String, val title: String, val state: String? = null, val projectName: String? = null) { val done get() = state == "done" }
@Serializable data class Tasks(val tasks: List<WorkTask>)

@Serializable data class Notice(val id: String, val app: String, val kind: String, val title: String, val detail: String? = null, val at: Long, val read: Boolean)
/** The list and how many are unread (the web's bell shows the same count). */
@Serializable data class Notices(val items: List<Notice>, val unread: Int = 0)
/** Where a result opens (`path`, as the web follows it) and what the app shows of it. */
@Serializable data class HitMeta(val path: String? = null, val kind: String? = null, val mime: String? = null, val start: Long? = null, val from: String? = null)
@Serializable data class SearchHit(val app: String, val id: String, val title: String, val snippet: String? = null, val meta: HitMeta? = null, val at: Long? = null)
@Serializable data class SearchResults(val results: List<SearchHit>)

@Serializable data class DocText(val name: String, val now: String, val label: String? = null)
@Serializable data class DocComment(val id: String, val author: String? = null, val body: String, val quote: String? = null, val resolved: Boolean? = null)
@Serializable data class DocComments(val comments: List<DocComment>)

@Serializable data class ImportAccount(val id: String, val login: String, val target: String, val state: String, val error: String? = null, val copied: Int = 0) { val failed get() = state == "failed" }
@Serializable data class MailImport(val id: String, val host: String, val accounts: List<ImportAccount>)
@Serializable data class Imports(val imports: List<MailImport>)

/** JSON bodies, built briefly. */
fun body(vararg pairs: Pair<String, Any?>) = buildJsonObject {
    for ((k, v) in pairs) when (v) {
        null -> {}
        is String -> put(k, v)
        is Number -> put(k, v)
        is Boolean -> put(k, v)
        is List<*> -> putJsonArray(k) { v.forEach { add(it.toString()) } }
        else -> put(k, v.toString())
    }
}
