package cc.ortus.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import cc.ortus.kit.Event
import cc.ortus.kit.HitMeta
import cc.ortus.kit.Today
import cc.ortus.kit.Room
import cc.ortus.kit.Rooms
import cc.ortus.kit.SearchHit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Review U6: the phone's navigation as the web's (no installation needed). */
class NavigationTest {
    @get:Rule val compose = createComposeRule()

    /** The bell in the top bar carries the unread count, and opens the list. */
    @Test fun theBellShowsTheUnreadCount() {
        var opened = false
        compose.setContent { TopActions(3, search = {}, notifications = { opened = true }) }
        compose.onNodeWithTag("unread", useUnmergedTree = true).assertTextEquals("3")
        compose.onNodeWithContentDescription("Notifications, 3 unread").assertExists()
        compose.onNodeWithTag("openNotifications").performClick()
        check(opened) { "the bell did not open the notifications" }
    }

    @Test fun noBadgeWhenAllIsRead() {
        compose.setContent { TopActions(0, search = {}, notifications = {}) }
        compose.onAllNodesWithTag("unread", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithContentDescription("Notifications").assertExists()
        compose.onNodeWithTag("openSearch").assertHasClickAction()
    }

    /** Every result is tappable and opens its item: a message its thread, a chat result its room, … */
    @Test fun aSearchResultOpensItsItem() {
        val mail = SearchHit("mail", "m1", "Gauge report", "The bridge gauge", HitMeta(path = "/mail?thread=t1"))
        val chat = SearchHit("chat", "\$e1", "#flood-response", "Gauge at 4.1 m", HitMeta(path = "/chat?room=r1&message=%24e1"))
        val task = SearchHit("tasks", "k1", "Check the gauge", null, HitMeta(path = "/tasks?task=k1"))
        var picked: SearchHit? = null
        compose.setContent { SearchHits(listOf(mail, chat, task)) { picked = it } }
        compose.onAllNodesWithTag("hit").assertCountEquals(3)
        compose.onNodeWithText("Gauge report").performClick()
        val rooms = Rooms(listOf(Room(id = "r1", name = "flood-response", kind = "channel")))
        runBlocking {
            assertEquals(Place.Thread("t1"), place(picked!!) { rooms })
            compose.onNodeWithText("#flood-response").performClick()
            assertEquals(Place.Channel(rooms.rooms[0], "# flood-response"), place(picked!!) { rooms })
            // No screen for tasks here: the web page (a Custom Tab).
            compose.onNodeWithText("Check the gauge").performClick()
            assertNull(place(picked!!) { rooms })
        }
    }

    /**
     * The floating tab bar: Mail, Chat, Calls, Calendar, More (Drive is
     * under More, named as on the web, not Files); the open tab is lit.
     */
    @Test fun theTabBarHasCallsAndMore() {
        var picked = -1
        compose.setContent { OrtusTheme { FloatingTabBar(0, { picked = it }) } }
        for (tab in listOf("mail", "chat", "calls", "calendar", "more")) compose.onNodeWithTag("tab-$tab").assertExists()
        compose.onNodeWithTag("tab-mail").assertIsSelected()
        compose.onNodeWithTag("tab-calls").assertIsNotSelected()
        compose.onAllNodesWithTag("tab-drive").assertCountEquals(0)
        compose.onAllNodesWithText("Drive").assertCountEquals(0)
        compose.onAllNodesWithText("Files").assertCountEquals(0)
        compose.onNodeWithText("Calls").assertExists()
        compose.onNodeWithTag("tab-calls").performClick()
        assertEquals(2, picked)
    }

    /** "In 1 h 8 min · Client review · Join", above the tab bar: Join opens the call. */
    @Test fun theJoinBannerOffersTheCall() {
        val now = 1_795_780_320_000L
        val next = Today.Next("Client review", now + 68 * 60_000, now + 113 * 60_000, call = "/calls?room=r9")
        var joined = false
        compose.setContent { OrtusTheme { JoinBanner(next, now) { joined = true } } }
        compose.onNodeWithText("Client review").assertExists()
        compose.onNodeWithText("In ", substring = true).assertExists()
        compose.onNodeWithContentDescription("Join the call: Client review").performClick()
        check(joined) { "Join did nothing" }
    }

    /** An event of the day: its kind and length, Join for its call (not once it is over), done once over. */
    @Test fun anEventCardSaysItsKindAndJoins() {
        val now = 1_795_780_320_000L
        val call = Event("e1", "Client review", now + 3_600_000, now + 6_300_000, kind = "meeting", call = "/calls?room=r9", organizer = "a@x", attendees = listOf(cc.ortus.kit.Attendee("b@x")))
        val over = Event("e2", "Render review", now - 7_200_000, now - 3_600_000, focus = true)
        var room: String? = null
        compose.setContent { OrtusTheme { androidx.compose.foundation.layout.Column { EventCard(call, now, {}) { room = it }; EventCard(over, now, {}) { room = "over" } } } }
        compose.onNodeWithText("Meeting · 45 min · 2 people", substring = true).assertExists()
        compose.onNodeWithText("Focus · 1 hr · done", substring = true).assertExists()
        compose.onAllNodesWithTag("joinEvent").assertCountEquals(1)
        compose.onNodeWithTag("joinEvent").performClick()
        assertEquals("r9", room)
    }

    /** The words found are lit, ignoring case and accents. */
    @Test fun searchLightsTheWordsFound() {
        val text = highlighted("Re: Harbour Library, harbour slab", listOf("harbour"))
        assertEquals(listOf(4 until 11, 21 until 28), text.spanStyles.map { it.start until it.end })
        val hits = listOf(
            SearchHit("mail", "m1", "Re: Harbour Library", "slab comments", HitMeta(path = "/mail?thread=t1")),
            SearchHit("chat", "r1", "harbour-library", null, HitMeta(path = "/chat?room=r1")),
            SearchHit("drive", "f1", "Harbour plan.pdf", null, HitMeta(path = "/drive?file=f1")),
        )
        compose.setContent { OrtusTheme { SearchHits(hits, listOf("harbour"), cc.ortus.kit.SearchKind.All) {} } }
        // Grouped as the board: rooms, files, mail.
        val tops = listOf("ROOMS", "FILES", "MAIL").map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        compose.onAllNodesWithTag("hit").assertCountEquals(3)
    }
}
