package cc.ortus.kit

import kotlinx.serialization.Serializable

/**
 * Today: what needs the person across apps, what comes next (with its
 * call) and what they had open lately, as core's start page has it
 * (GET /today). The phone's Mail tab opens on "Needs you".
 */
@Serializable
data class Today(val needs: List<Item> = emptyList(), val next: List<Next> = emptyList(), val recent: List<Item> = emptyList()) {
    /**
     * Something waiting for the person: an approval or a signature
     * ("approval", "review"), mail to answer, a mention, comments for
     * them, a task due, an invitation.
     */
    @Serializable
    data class Item(
        val kind: String = "",
        val title: String = "",
        /** Who and what, short ("Sofia Reyes", "#room · Daniel Okafor"). */
        val detail: String = "",
        val at: Long = 0,
        val due: Long? = null,
        /** Where it opens on the web. */
        val path: String = "/",
        /** How many (comments, attachments), when that is the point. */
        val count: Long? = null,
    ) {
        val id: String get() = "$kind $path"
        /** Where it opens on the phone. */
        val target: HitTarget get() = targetOf(path)
        /** An approval or a signature (docs names a signing step "review"). */
        val decides: Boolean get() = kind == "approval" || kind == "review"

        /** A mention's room and author ("#room · Name"), or only the author (a direct message). */
        val placeAndWho: Pair<String?, String>
            get() {
                val parts = detail.split(" · ")
                if (parts.size < 2) return null to detail
                return parts[0] to parts.drop(1).joinToString(" · ")
            }
    }

    /** Something coming up: an event, with its call when it has one. */
    @Serializable
    data class Next(
        val title: String = "",
        val start: Long = 0,
        val end: Long = 0,
        val path: String? = null,
        /** Where its call is joined ("/calls?room=…"), if it has one. */
        val call: String? = null,
        val people: Long? = null,
        val place: String? = null,
    ) {
        /** The room its call is in. */
        val callRoom: String? get() = Push.callRoom(call)
    }

    /**
     * The call to offer above the tab bar: the next event's, when it has a
     * call and starts within `within` ms (or has started and not ended).
     */
    fun joinable(now: Long, within: Long = 2 * 3_600_000L): Next? {
        val first = next.firstOrNull() ?: return null
        if (first.callRoom == null || first.end <= now || first.start - now > within) return null
        return first
    }

    companion object {
        /** Whole minutes until `at` (0 once it has come). */
        fun minutes(until: Long, now: Long): Int = maxOf(0, Math.ceil((until - now) / 60_000.0).toInt())
    }
}

suspend fun Client.today(): Today = call("GET", "/today")
