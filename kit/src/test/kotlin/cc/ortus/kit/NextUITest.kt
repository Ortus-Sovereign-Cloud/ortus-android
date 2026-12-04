package cc.ortus.kit

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One request as the transport saw it. */
data class Seen(val method: String, val url: String, val headers: Map<String, String>, val body: ByteArray?) {
    val path: String get() = java.net.URI(url).rawPath
    val json: JsonObject get() = cc.ortus.kit.json.parseToJsonElement(String(body!!)).jsonObject
}

/** A transport that answers each request with the next of `bodies` (the last again when they run out). */
class Scripted(private vararg val bodies: String, private val status: Int = 200) : Transport {
    val seen = mutableListOf<Seen>()
    override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Pair<Int, ByteArray> {
        seen += Seen(method, url, headers, body)
        return status to bodies[minOf(seen.size - 1, bodies.size - 1)].toByteArray()
    }
}

/** What the phones' Next UI screens read and work out: Today, the calendar's kinds, calls going on, files in chat, search's kinds. */
class TodayTest {
    private val body = """{"needs":[{"kind":"review","title":"Flood response plan 2026","detail":"Taras Bondar","at":1795700000000,"due":1795784400000,"path":"/docs?review=rv1"},{"kind":"mail","title":"Gauge report","detail":"Anna Kowalska","at":1795700000000,"path":"/mail?thread=t1","count":2},{"kind":"mention","title":"“Can we show the renders?”","detail":"#harbour-library · Daniel Okafor","at":1795700000000,"path":"/chat?room=r1&message=m1"},{"kind":"comments","title":"Competition brief","detail":"","at":1795700000000,"path":"/docs?doc=d1","count":2},{"kind":"task","title":"Order sandbags","detail":"Depot","at":1,"path":"/tasks?project=p&task=k"}],"next":[{"title":"Client review","start":1795784400000,"end":1795787100000,"path":"/calendar?event=e1","call":"/calls?room=r9","people":6}],"recent":[]}"""

    @Test fun itAsksAndReads() = runBlocking {
        val t = Scripted(body)
        val today = Client("https://ortus.example", "t", t).today()
        assertEquals("https://ortus.example/api/v1/today", t.seen[0].url)
        assertEquals(5, today.needs.size)
        assertTrue(today.needs[0].decides, "a signing step is an approval")
        assertEquals(HitTarget.Approvals, today.needs[0].target)
        assertNotNull(today.needs[0].due)
        assertEquals(HitTarget.Thread("t1"), today.needs[1].target)
        assertEquals(HitTarget.Room("r1"), today.needs[2].target)
        assertEquals("#harbour-library", today.needs[2].placeAndWho.first)
        assertEquals("Daniel Okafor", today.needs[2].placeAndWho.second)
        assertEquals(HitTarget.Doc("d1"), today.needs[3].target)
        assertEquals(2L, today.needs[3].count)
        assertEquals(HitTarget.Web("/tasks?project=p&task=k"), today.needs[4].target)
        assertEquals("r9", today.next[0].callRoom)
        assertEquals(6L, today.next[0].people)
    }

    @Test fun anOlderOrEmptyAnswer() {
        val today = json.decodeFromString(Today.serializer(), """{"needs":[{"kind":"x","title":"t","path":"/x"}]}""")
        assertEquals("", today.needs[0].detail)
        assertEquals(emptyList(), today.next)
        assertNull(Today().joinable(System.currentTimeMillis()))
    }

    @Test fun theJoinBanner() {
        val today = json.decodeFromString(Today.serializer(), body)
        val start = 1_795_784_400_000L
        // 1 h 8 min before: offered, with the minutes to say.
        val before = start - 68 * 60_000L
        assertEquals("Client review", today.joinable(before)?.title)
        assertEquals(68, Today.minutes(start, before))
        // Three hours before: not yet.
        assertNull(today.joinable(start - 3 * 3_600_000L))
        // Going on: still; over: no more.
        assertNotNull(today.joinable(start + 600_000))
        assertEquals(0, Today.minutes(start, start + 600_000))
        assertNull(today.joinable(start + 3_600_000))
        // No call: no banner.
        assertNull(Today(next = listOf(Today.Next("Lunch", start, start + 2_700_000))).joinable(before))
    }
}

class CalendarKindTest {
    private fun event(kind: String?, start: Long, minutes: Long, focus: Boolean? = null, call: String? = null) =
        Event(java.util.UUID.randomUUID().toString(), "e", start * 1000, (start + minutes * 60) * 1000, kind = kind, focus = focus, call = call)

    @Test fun kindsAndCalls() = runBlocking {
        val t = Scripted("""{"events":[{"id":"e1","summary":"Client review","start":2000,"end":3000,"kind":"meeting","call":"/calls?room=r1","organizer":"a@x","attendees":[{"email":"b@x"},{"email":"A@x"}]},{"id":"e2","summary":"Write","start":1000,"end":1500,"focus":true}]}""")
        val events = Client("https://ortus.example", "t", t).events(0, 86_400_000)
        assertEquals(listOf("e2", "e1"), events.map { it.id })
        assertEquals("focus", events[0].kindName, "an older installation's focus flag")
        assertEquals("meeting", events[1].kindName)
        assertEquals("r1", events[1].callRoom)
        assertNull(events[0].callRoom)
        assertEquals(2, events[1].people)
        assertEquals("meeting", event("party", 0, 1).kindName, "an unknown kind")
    }

    @Test fun theDaysSummaryAndNow() {
        val nine = 9 * 3600L
        val events = listOf(
            event("focus", nine, 60),
            event("meeting", nine + 7200, 30),
            event("focus", nine + 4 * 3600, 120),
            event("meeting", nine + 6 * 3600, 45, call = "/calls?room=r"),
            event("deadline", nine + 8 * 3600, 0),
        )
        // At 13:30: the first focus is over, the second (13:00-15:00) half gone.
        val now = (nine + 4 * 3600 + 1800) * 1000
        val s = DaySummary.of(events, now)
        assertEquals(2, s.meetings)
        assertEquals(90 * 60_000L, s.focusLeft)
        assertEquals(3, DaySummary.nowIndex(events, now))
        assertTrue(events[1].done(now))
        assertFalse(events[2].done(now))
        assertEquals(0, DaySummary.nowIndex(events, 0))
        assertEquals(5, DaySummary.nowIndex(events, 86_000_000))
    }

    @Test fun aNewEvent() = runBlocking {
        val t = Scripted("""{"id":"e1"}""")
        Client("https://ortus.example", "t", t).addEvent(" Site visit ", 1_000_000, 2_800_000, "focus", addresses("anna@x.example, olena@y.example;nobody"), call = true, timeZone = "Europe/Warsaw")
        val r = t.seen[0]
        assertEquals("POST", r.method)
        assertEquals("https://ortus.example/api/v1/calendar/events", r.url)
        val sent = r.json
        assertEquals("Site visit", sent["summary"]!!.jsonPrimitive.content)
        assertEquals("1000000", sent["start"]!!.jsonPrimitive.content)
        assertEquals("2800000", sent["end"]!!.jsonPrimitive.content)
        assertEquals("focus", sent["kind"]!!.jsonPrimitive.content)
        assertEquals("true", sent["focus"]!!.jsonPrimitive.content)
        assertEquals("true", sent["call"]!!.jsonPrimitive.content)
        assertEquals(listOf("anna@x.example", "olena@y.example"), sent["attendees"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("Europe/Warsaw", sent["tz"]!!.jsonPrimitive.content)
    }
}

class LiveCallTest {
    @Test fun callsGoingOn() = runBlocking {
        val t = Scripted("""{"live":[{"room":"r1","name":"harbour-library","kind":"channel","startedAt":1795784400000,"people":[{"id":"u1","name":"Jonas Berg"},{"id":"u2","name":"Sofia Reyes"}]}]}""")
        val live = Client("https://ortus.example", "t", t).liveCalls()
        assertEquals("https://ortus.example/api/v1/calls/live", t.seen[0].url)
        assertEquals("r1", live[0].room)
        assertEquals(2, live[0].people?.size)
        assertEquals(1_795_784_400_000L, live[0].startedAt)
    }

    @Test fun theCallsClockAndPeople() {
        val info = json.decodeFromString(CallInfo.serializer(), """{"id":"c","room":"r","startedAt":1000,"sessions":[{"session":"s1","user":"u1"},{"session":"s2","user":"u1"},{"session":"s3","user":"u2"}],"people":{}}""")
        assertEquals(2, info.peopleCount, "one person on two devices is one")
        assertEquals(1000L, info.startedAt)
        assertEquals("0:00", CallClock.elapsed(-5))
        assertEquals("4:05", CallClock.elapsed(245))
        assertEquals("24:18", CallClock.elapsed(24 * 60 + 18))
        assertEquals("1:02:03", CallClock.elapsed(3723))
    }

    @Test fun theSpeakerAndTheStrip() {
        val all = listOf("s1", "s2", "s3")
        assertEquals("s2", CallClock.speaker(mapOf("s1" to 0.01, "s2" to 0.4, "s3" to 0.2), "s1", all))
        assertEquals("s3", CallClock.speaker(mapOf("s1" to 0.01), "s3", all), "quiet: whoever spoke last")
        assertEquals("s1", CallClock.speaker(emptyMap(), "gone", all), "else the first")
        assertNull(CallClock.speaker(mapOf("x" to 1.0), null, emptyList()))
        assertEquals(listOf("a", "b", "c"), CallClock.strip(listOf("a", "b", "c")).first)
        val four = CallClock.strip(listOf("a", "b", "c", "d"))
        assertEquals(listOf("a", "b"), four.first)
        assertEquals(2, four.second)
    }
}

class ChatFileTest {
    @Test fun filesInMessagesAndTheRoomsPeople() = runBlocking {
        val messages = json.decodeFromString(Messages.serializer(), """{"messages":[{"id":"${'$'}1","sender":"@u:o","text":"facade-v4.png","at":1,"file":{"id":"f1","name":"facade-v4.png","mime":"image/png"}},{"id":"${'$'}2","sender":"@u:o","text":"See plan.pdf","at":2,"file":{"id":"f2","name":"plan.pdf","mime":"application/pdf"}},{"id":"${'$'}3","sender":"@u:o","text":"hi","at":3}],"people":{}}""")
        assertTrue(messages.messages[0].file?.isImage == true)
        assertEquals("", messages.messages[0].shownText, "the name is not said twice")
        assertEquals("See plan.pdf", messages.messages[1].shownText)
        assertEquals("PDF", messages.messages[1].file?.badge)
        assertNull(messages.messages[2].file)
        val t = Scripted("""{"id":"r1","members":[{"id":"@a:o","state":"join"},{"id":"@b:o","state":"join"},{"id":"@c:o","state":"invite"}]}""")
        assertEquals(2, Client("https://ortus.example", "t", t).room("r1").people)
        assertEquals("https://ortus.example/api/v1/chat/rooms/r1", t.seen[0].url)
    }

    @Test fun days() {
        val utc = java.time.ZoneOffset.UTC
        val h = { x: Long -> x * 3_600_000 }
        assertEquals(setOf(0, 2), ChatDays.starts(listOf(h(1), h(5), h(25), h(26)), utc))
        assertEquals(emptySet(), ChatDays.starts(emptyList(), utc))
    }

    @Test fun aFileGoesUpIntoChatFilesThenIntoTheRoom() = runBlocking {
        val t = Scripted(
            """{"items":[{"id":"x","name":"Chat files","kind":"file"}],"path":[]}""",
            """{"id":"folder1","name":"Chat files","kind":"folder"}""",
            """{"id":"up1","partSize":4}""",
            "{}", "{}", "{}",
            """{"id":"file1","name":"a.txt","kind":"file"}""",
            """{"id":"${'$'}m"}""",
        )
        val client = Client("https://ortus.example", "t", t)
        val folder = client.topFolder(listOf("Chat files"))
        assertEquals("folder1", folder, "a file of that name is not the folder: one is made")
        val id = client.upload("a.txt", "text/plain", "0123456789".toByteArray(), folder)
        assertEquals("file1", id)
        client.sayFile(id, "r1")
        val r = t.seen
        assertEquals("/api/v1/drive/folders", r[1].path)
        assertEquals("10", r[2].json["size"]!!.jsonPrimitive.content)
        assertEquals("folder1", r[2].json["parent"]!!.jsonPrimitive.content)
        // Three parts of at most four bytes, numbered from 0.
        assertEquals(listOf("PUT", "PUT", "PUT"), r.subList(3, 6).map { it.method })
        assertEquals(listOf("/api/v1/drive/uploads/up1/parts/0", "/api/v1/drive/uploads/up1/parts/1", "/api/v1/drive/uploads/up1/parts/2"), r.subList(3, 6).map { it.path })
        assertEquals(listOf("0123", "4567", "89"), r.subList(3, 6).map { String(it.body!!) })
        assertEquals("application/octet-stream", r[3].headers["Content-Type"])
        assertEquals("ortus", r[3].headers["X-Requested-With"])
        assertEquals("/api/v1/drive/uploads/up1/finish", r[6].path)
        assertEquals("file1", r[7].json["file"]!!.jsonPrimitive.content)
        assertEquals("", r[7].json["text"]!!.jsonPrimitive.content)
    }

    @Test fun neverIntoASealedRoom() = runBlocking {
        val t = Scripted("{}")
        val client = Client("https://ortus.example", "t", t)
        client.sealedRooms.add("r1")
        val e = assertFailsWith<SealedRoom> { client.sayFile("f1", "r1") }
        assertEquals("r1", e.room)
        assertTrue(t.seen.isEmpty())
    }

    @Test fun aThumbnailIsBytes() = runBlocking {
        val t = Scripted("PNG")
        val data = Client("https://ortus.example", "t", t).thumbnail("f 1")
        assertEquals("PNG", String(data))
        assertEquals("https://ortus.example/api/v1/drive/items/f%201/thumbnail", t.seen[0].url)
        assertEquals("Bearer t", t.seen[0].headers["Authorization"])
        val failing = Client("https://ortus.example", "t", Scripted("""{"error":{"code":"not_found","message":"No preview."}}""", status = 404))
        assertEquals(404, assertFailsWith<ApiError> { failing.thumbnail("f1") }.status)
    }
}

class SearchKindTest {
    private fun hit(app: String, id: String) = SearchHit(app, id, "t")

    @Test fun chipsAndGroups() = runBlocking {
        val hits = listOf(hit("mail", "m1"), hit("people", "p1"), hit("calendar", "e1"), hit("drive", "f1"), hit("chat", "r1"), hit("docs", "d1"), hit("mail", "m2"))
        assertEquals(listOf("rooms", "files", "people", "mail", "calendar"), SearchKind.All.grouped(hits).map { it.first })
        assertEquals(listOf("f1", "d1"), SearchKind.All.grouped(hits)[1].second.map { it.id })
        assertEquals(listOf("mail"), SearchKind.Mail.grouped(hits).map { it.first })
        assertEquals(listOf("m1", "m2"), SearchKind.Mail.grouped(hits)[0].second.map { it.id })
        assertEquals(emptyList(), SearchKind.People.grouped(listOf(hit("mail", "m1"))).map { it.first })
        assertTrue(SearchKind.Rooms.admits(hit("chat", "r")))
        assertFalse(SearchKind.Files.admits(hit("people", "p")))
        val t = Scripted("""{"results":[],"words":["harbour"]}""")
        assertEquals(listOf("harbour"), Client("https://ortus.example", "t", t).find("harbour from:anna").words)
    }

    @Test fun highlights() {
        val text = "Re: Harbour Library, harbour slab"
        assertEquals(listOf("Harbour", "harbour"), Highlight.ranges(text, listOf("harbour")).map { text.substring(it) })
        val accented = "Façade renders"
        assertEquals(listOf("Façade ren"), Highlight.ranges(accented, listOf("facade", "ade ren")).map { accented.substring(it) })
        assertEquals(emptyList(), Highlight.ranges("x", listOf("")))
        assertEquals(listOf("gauge", "report"), Highlight.words(" gauge  report from:anna "))
    }

    @Test fun recentSearches() {
        var list = emptyList<String>()
        for (w in listOf("a", "b", "c", "d", "e", "f", "g", "h", "i")) list = RecentSearches.adding(w, list)
        assertEquals(listOf("i", "h", "g", "f", "e", "d", "c", "b"), list, "the last eight, newest first")
        list = RecentSearches.adding(" E ", list)
        assertEquals(listOf("E", "i", "h", "g", "f", "d", "c", "b"), list, "once each")
        assertEquals(list, RecentSearches.adding("  ", list))
        val dir = kotlin.io.path.createTempDirectory("ortus-recent").toFile()
        try {
            val kept = RecentSearches(java.io.File(dir, "recent.json"))
            assertEquals(emptyList(), kept.load())
            kept.add("gauge")
            assertEquals(listOf("lintel", "gauge"), kept.add("lintel"))
            assertEquals(listOf("lintel", "gauge"), RecentSearches(java.io.File(dir, "recent.json")).load())
            kept.clear()
            assertEquals(emptyList(), kept.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun approvalsOpenOnThePhone() {
        assertEquals(HitTarget.Approvals, targetOf("/approvals"))
        assertEquals(HitTarget.Approvals, targetOf("/docs?review=rv1"))
        assertEquals(HitTarget.Web("/"), targetOf("https://evil.example/x"))
    }
}

class MailCategoryTest {
    @Test fun theInboxByCategory() = runBlocking {
        val t = Scripted(
            """{"methodResponses":[["Mailbox/get",{"list":[{"id":"mb1","role":"inbox"}]},"b"]]}""",
            """{"methodResponses":[["Email/query",{"ids":["e1"]},"q"],["Email/get",{"list":[{"id":"e1","threadId":"t1","subject":"Gauge","receivedAt":"2026-12-04T08:00:00Z","preview":"The bridge"}]},"l"],["Email/query",{"total":3},"u-important"],["Email/query",{"total":0},"u-other"],["Email/query",{"total":1},"u-feeds"]]}""",
        )
        val page = Client("https://ortus.example", "t", t).inbox("important")
        assertEquals("The bridge", page.emails[0].preview)
        assertEquals(mapOf("important" to 3, "other" to 0, "feeds" to 1), page.unread)
        val filter = t.seen[1].json["methodCalls"]!!.jsonArray[0].jsonArray[1].jsonObject["filter"].toString()
        assertTrue("\"ortusCategory\":\"important\"" in filter, filter)
    }
}
