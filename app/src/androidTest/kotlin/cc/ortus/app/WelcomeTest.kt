package cc.ortus.app

import android.content.Intent
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** The phone steps against a real Ortus on the CI machine (10.0.2.2). */
class WelcomeTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val args = InstrumentationRegistry.getArguments()

    /**
     * Waits for [ready]; when the app shows an error instead (or time runs
     * out), fails with the error's text, so CI says what went wrong.
     */
    private fun waitFor(what: String, ready: () -> Boolean) {
        val error = { compose.onAllNodesWithTag("error").fetchSemanticsNodes() }
        runCatching { compose.waitUntil(60_000) { ready() || error().isNotEmpty() } }
        if (!ready()) {
            val text = error().flatMap { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty() }.joinToString { it.text }
            val screen = compose.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().flatMap { root ->
                fun walk(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
                    n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty().map { it.text } +
                        listOfNotNull(n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)?.let { "#$it" }) +
                        n.children.flatMap { walk(it) }
                walk(root)
            }
            val log = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("logcat -d -t 200 ortus:V AndroidRuntime:E System.err:W OkHttp:V *:S").let { fd ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().readText()
            }
            throw AssertionError("$what did not show; the app says: ${text.ifEmpty { "(nothing)" }}; on screen: ${screen.joinToString(" | ")}\nlog:\n$log")
        }
    }

    /** A check that always runs (Kotlin's assert is off on Android). */
    /** A link names its installation; the person says yes. */
    private fun confirmLink() {
        waitFor("the link's installation to confirm") { compose.onAllNodesWithTag("confirmLink").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("confirmLink").performClick()
    }

    private fun check(ok: Boolean, what: String) { if (!ok) throw AssertionError(what) }

    /** Each import account as login:state:copied, from the server. */
    private fun importStates(server: String, token: String): String {
        val c = java.net.URL("$server/api/v1/mail/admin/imports").openConnection() as java.net.HttpURLConnection
        c.setRequestProperty("Authorization", "Bearer $token")
        val imports = org.json.JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("imports")
        val out = mutableListOf<String>()
        for (i in 0 until imports.length()) {
            val accounts = imports.getJSONObject(i).getJSONArray("accounts")
            for (j in 0 until accounts.length()) {
                val a = accounts.getJSONObject(j)
                out += "${a.getString("login")}:${a.getString("state")}:${minOf(a.optInt("copied", 0), 1)}"
            }
        }
        return out.sorted().joinToString(",")
    }

    /** Runs the step when there is an Ortus; in CI its absence fails. */
    private fun need(vararg values: String) {
        val there = values.all { it.isNotEmpty() }
        if (!there && args.getString("ortusLive") == "1") throw AssertionError("ORTUS_SERVER and the codes are not set")
        assumeTrue(there)
    }

    /** S3.2: the code from the welcome letter, then the phone becomes the key; then her inbox and a reply. */
    @Test fun thePhoneBecomesTheKey() {
        val server = args.getString("ortusServer").orEmpty()
        val code = args.getString("ortusCode").orEmpty()
        need(server, code)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, MainActivity::class.java).putExtra("reset", true).putExtra("server", server).putExtra("code", code)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the join screen") { compose.onAllNodesWithText("Continue").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Continue").performClick()
            waitFor("the welcome screen") { compose.onAllNodesWithTag("welcome").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("makeKey").performClick()
            waitFor("the tab bar after making the key") { compose.onAllNodesWithTag("tab-more").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("tab-more").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("iryna@ministry.example").fetchSemanticsNodes().isNotEmpty() }
            // The floating tab bar: Mail, Chat, Calls, Calendar, More; Drive
            // (named as on the web, not Files) is under More.
            for (tab in listOf("mail", "chat", "calls", "calendar", "more")) compose.onNodeWithTag("tab-$tab").assertExists()
            compose.onAllNodesWithTag("tab-drive").assertCountEquals(0)
            compose.onNodeWithTag("tab-more").assertIsSelected()
            compose.onNodeWithTag("drive").assertExists().assertTextContains("Drive")
            // Review U6: search in the top bar, full screen, and a result
            // opens its item (Anna's message, in its thread).
            compose.onNodeWithTag("openNotifications").assertExists()
            compose.onNodeWithTag("openSearch").performClick()
            compose.onNodeWithTag("searchWords").performTextInput("Gauge")
            compose.onNodeWithTag("searchWords").performImeAction()
            val gauge = hasTestTag("hit") and hasText("Gauge report", substring = true)
            waitFor("Anna's message among the results") { compose.onAllNodes(gauge).fetchSemanticsNodes().isNotEmpty() }
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            // The kind chips: People has no mail; Mail has it again.
            compose.onNodeWithTag("kind-all").assertIsSelected()
            compose.onNodeWithTag("kind-people").performClick()
            compose.onNodeWithTag("kind-people").assertIsSelected()
            compose.waitForIdle()
            check(compose.onAllNodes(gauge).fetchSemanticsNodes().isEmpty(), "mail under People")
            compose.onNodeWithTag("kind-mail").performClick()
            waitFor("mail under Mail") { compose.onAllNodes(gauge).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(gauge)[0].performClick()
            waitFor("the result's thread") { compose.onAllNodesWithTag("reply").fetchSemanticsNodes().isNotEmpty() }
            // Back in search: the words cleared, the recent searches kept on the phone.
            backTo("search") { compose.onAllNodesWithTag("searchWords").fetchSemanticsNodes().isNotEmpty() }
            waitFor("the field's Clear") { compose.onAllNodesWithTag("clearWords").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("clearWords").performClick()
            waitFor("Gauge among the recent searches") { compose.onAllNodes(hasTestTag("recentSearch") and hasText("Gauge")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("searchCancel").performClick()
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            waitFor("the tab bar again") { compose.onAllNodesWithTag("tab-mail").fetchSemanticsNodes().isNotEmpty() }
            // The Mail tab opens on Needs you: the flood plan Taras sent her to sign.
            compose.onNodeWithTag("tab-mail").performClick()
            waitFor("the Needs you pill") { compose.onAllNodesWithTag("needsYou").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("needsYou").assertIsSelected()
            waitFor("the plan to sign") { compose.onAllNodesWithText("Sign: Flood response plan 2026", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("needsYou").assertTextContains("Needs you · ", substring = true)
            check(compose.onAllNodes(hasTestTag("needsYou") and hasText("Needs you · 0")).fetchSemanticsNodes().isEmpty(), "a count of none")
            // Everything: her inbox, Anna's mail; the thread; a quick reply goes out.
            compose.onNodeWithTag("everything").performClick()
            compose.onNodeWithTag("everything").assertIsSelected()
            waitFor("the Important category") { compose.onAllNodesWithTag("category-important").fetchSemanticsNodes().isNotEmpty() }
            waitFor("Anna's mail in the inbox") { compose.onAllNodesWithText("Gauge report and updated shelter agreement").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Gauge report and updated shelter agreement").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("reply").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("reply").performTextInput("Thanks, will review")
            compose.onNodeWithTag("send").performClick()
            waitFor("the reply sent") { compose.onAllNodesWithText("Sent.").fetchSemanticsNodes().isNotEmpty() }
            // Her reply is in Sent, with whom it went to. (The first Back
            // may only close the keyboard; then one more leaves the thread.)
            backTo("the folders") { compose.onAllNodesWithText("Sent").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Sent").performClick()
            waitFor("the reply in Sent") { compose.onAllNodesWithText("Gauge report", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Inbox").performClick()
            // A new message to Taras (who has joined), picked from the suggestions.
            compose.onNodeWithTag("compose").performClick()
            waitFor("the compose screen") { compose.onAllNodesWithTag("to").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("to").performTextInput("taras")
            waitFor("a suggestion for Taras") { compose.onAllNodesWithText("taras@ministry.example").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("taras@ministry.example").performClick()
            compose.onNodeWithTag("subject").performTextInput("Depot keys")
            compose.onNodeWithTag("message").performTextInput("The keys are with the guard.")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            // Send works once her addresses are known (From).
            waitFor("Send enabled and in sight") { runCatching { compose.onNodeWithTag("sendMessage").assertIsEnabled().assertIsDisplayed() }.isSuccess }
            compose.onNodeWithTag("sendMessage").performClick()
            waitFor("the new message sent") { compose.onAllNodesWithText("Sent.").fetchSemanticsNodes().isNotEmpty() }
            // S1.9: she signs the flood plan with the phone's key.
            compose.onNodeWithTag("tab-more").performClick()
            compose.onNodeWithTag("foryou").performClick()
            compose.waitUntil(20_000) { compose.onAllNodesWithText("Flood response plan 2026").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("decide").performClick()
            compose.waitUntil(20_000) { compose.onAllNodesWithText("Signed.").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    /** Back (the keyboard first, then screens) until [there]. */
    private fun backTo(what: String, there: () -> Boolean) {
        for (i in 0 until 4) {
            compose.waitForIdle()
            if (there()) return
            androidx.test.espresso.Espresso.pressBackUnconditionally()
        }
        waitFor(what, there)
    }

    /** The owner's API, as the web uses it: status and text. */
    private fun api(server: String, session: String, method: String, path: String, body: String? = null, bytes: ByteArray? = null): Pair<Int, String> {
        val c = java.net.URL("$server/api/v1$path").openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.requestMethod = method
        c.setRequestProperty("Authorization", "Bearer $session")
        c.setRequestProperty("X-Requested-With", "ortus")
        if (body != null || bytes != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", if (bytes != null) "application/octet-stream" else "application/json")
            c.outputStream.use { it.write(bytes ?: body!!.toByteArray()) }
        }
        val status = c.responseCode
        return status to ((if (status in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty())
    }

    /** A picture into the owner's Drive (as the web uploads it); its id. */
    private fun upload(server: String, session: String, name: String, png: ByteArray): String {
        val (s1, started) = api(server, session, "POST", "/drive/uploads", """{"name":"$name","size":${png.size},"mime":"image/png","parent":""}""")
        check(s1 == 200, "the upload: $started")
        val up = org.json.JSONObject(started).getString("id")
        check(api(server, session, "PUT", "/drive/uploads/$up/parts/0", bytes = png).first == 200, "the upload's part")
        val (s2, finished) = api(server, session, "POST", "/drive/uploads/$up/finish", "{}")
        check(s2 == 200, "the upload's end: $finished")
        return org.json.JSONObject(finished).getString("id")
    }

    /** An invitation page on the phone hands the app its link (ortus://join): the app joins with it. */
    @Test fun anInvitationLinkOpensTheApp() {
        val server = args.getString("ortusServer").orEmpty()
        val code = args.getString("ortusLinkCode").orEmpty()
        need(server, code)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val link = android.net.Uri.Builder().scheme("ortus").authority("join")
            .appendQueryParameter("server", server).appendQueryParameter("code", code).build()
        val intent = Intent(Intent.ACTION_VIEW, link, context, MainActivity::class.java).putExtra("reset", true)
        ActivityScenario.launch<MainActivity>(intent).use {
            confirmLink()
            waitFor("the welcome screen after the link") { compose.onAllNodesWithTag("welcome").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    /** "Sign in on your phone" from the web: the code from the owner's web session signs the app in. */
    @Test fun aPhoneSignInCodeFromTheWeb() {
        val server = args.getString("ortusServer").orEmpty()
        val session = args.getString("ortusOwnerSession").orEmpty()
        val totp = args.getString("ortusOwnerTotp").orEmpty()
        need(server, session, totp)
        val c = java.net.URL("$server/api/v1/me/phone-link").openConnection() as java.net.HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        // A session of the last ten minutes: made now (CI's own is older by the time this runs).
        c.setRequestProperty("Authorization", "Bearer ${Owner.freshSession(server, totp, session)}")
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("X-Requested-With", "ortus")
        c.outputStream.use { it.write("{}".toByteArray()) }
        check(c.responseCode == 200, "the phone sign-in code: ${c.responseCode} ${c.errorStream?.bufferedReader()?.readText()}")
        val link = org.json.JSONObject(c.inputStream.bufferedReader().readText()).getString("link")
        val code = link.substringAfterLast("p=")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val open = android.net.Uri.Builder().scheme("ortus").authority("signin")
            .appendQueryParameter("server", server).appendQueryParameter("code", code).build()
        val intent = Intent(Intent.ACTION_VIEW, open, context, MainActivity::class.java).putExtra("reset", true)
        // A channel (its call opens in the app), with a picture in it from
        // the owner's Drive; an event with a call in half an hour.
        val (madeStatus, made) = api(server, session, "POST", "/chat/rooms", """{"kind":"channel","name":"phone-calls"}""")
        check(madeStatus == 200, "the channel: $made")
        val roomId = org.json.JSONObject(made).getString("id")
        val onePixel = android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==", android.util.Base64.DEFAULT)
        val picture = upload(server, session, "site-plan.png", onePixel)
        val (saidStatus, said) = api(server, session, "POST", "/chat/rooms/$roomId/messages", """{"text":"","file":"$picture"}""")
        check(saidStatus == 200, "the picture in the room: $said")
        val start = System.currentTimeMillis() + 30 * 60_000
        val (eventStatus, event) = api(server, session, "POST", "/calendar/events", """{"summary":"Readiness check","start":$start,"end":${start + 1_800_000},"kind":"meeting","call":true,"attendees":[]}""")
        check(eventStatus == 200, "the event: $event")
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.apply {
            grantRuntimePermission(context.packageName, android.Manifest.permission.CAMERA)
            grantRuntimePermission(context.packageName, android.Manifest.permission.RECORD_AUDIO)
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            confirmLink()
            waitFor("the welcome screen after the sign-in code") { compose.onAllNodesWithTag("welcome").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("makeKey").performClick()
            waitFor("the tab bar after making the key") { compose.onAllNodesWithTag("tab-chat").fetchSemanticsNodes().isNotEmpty() }

            // The Mail tab: the Join banner when the installation gives the
            // event's call to the start page (an older one gives none: no banner).
            waitFor("the Mail tab") { compose.onAllNodesWithTag("needsYou").fetchSemanticsNodes().isNotEmpty() }
            val next = org.json.JSONObject(api(server, session, "GET", "/today").second).optJSONArray("next")?.optJSONObject(0)
            if (next?.opt("call") is String) {
                waitFor("the Join banner") { compose.onAllNodesWithTag("joinBanner").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("joinCall").assertExists()
            } else {
                runCatching { compose.waitUntil(3_000) { compose.onAllNodesWithTag("joinBanner").fetchSemanticsNodes().isNotEmpty() } }
                check(compose.onAllNodesWithTag("joinBanner").fetchSemanticsNodes().isEmpty(), "a Join banner without a call")
            }

            // The calendar: the day as a timeline with Now; New event adds one.
            compose.onNodeWithTag("tab-calendar").performClick()
            waitFor("the Now line") { compose.onAllNodesWithTag("nowLine").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("daySummary").assertExists()
            if (java.time.LocalDate.now() == java.time.Instant.ofEpochMilli(start).atZone(java.time.ZoneId.systemDefault()).toLocalDate()) {
                waitFor("the event in the timeline") { compose.onAllNodesWithText("Readiness check", substring = true).fetchSemanticsNodes().isNotEmpty() }
            }
            compose.onNodeWithTag("newEvent").performClick()
            waitFor("the New event sheet") { compose.onAllNodesWithTag("eventTitle").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("eventTitle").performTextInput("Depot inventory")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            compose.onNodeWithTag("eventSave").performClick()
            waitFor("the new event") {
                compose.onAllNodesWithText("Depot inventory", substring = true).fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithTag("eventTitle").fetchSemanticsNodes().isEmpty()
            }

            // The room: its people in the header, the picture from Drive, the
            // day it starts, one's own message on the trailing side.
            compose.onNodeWithTag("tab-chat").performClick()
            waitFor("the channel") { compose.onAllNodesWithText("phone-calls", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("phone-calls", substring = true)[0].performClick()
            waitFor("how many are in the room") { compose.onAllNodesWithTag("roomPeople").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("roomPeople").assertTextEquals("1 person")
            check(compose.onAllNodesWithTag("e2eLock").fetchSemanticsNodes().isEmpty(), "a lock on a plain room")
            compose.onNodeWithTag("attach").assertExists()
            waitFor("the picture's thumbnail") { compose.onAllNodes(hasTestTag("fileImage") and hasContentDescription("site-plan.png", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("dayDivider").assertTextEquals("Today")
            compose.onNodeWithTag("message").performTextInput("On my way")
            compose.onNodeWithTag("sendChat").performClick()
            val mine = hasTestTag("own") and hasAnyDescendant(hasText("On my way"))
            waitFor("one's own message") { compose.onAllNodes(mine).fetchSemanticsNodes().isNotEmpty() }
            val own = compose.onAllNodes(mine)[0].onChildren().filter(hasText("On my way"))[0].fetchSemanticsNode().boundsInRoot
            val width = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
            check(own.right > width / 2, "one's own message on the trailing side: $own in $width")
            androidx.test.espresso.Espresso.closeSoftKeyboard()

            compose.onNodeWithTag("call").performClick()
            waitFor("the call screen") { compose.onAllNodesWithTag("call").fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithTag("hangUp").fetchSemanticsNodes().isNotEmpty() }
            // Natively: the phone joined and the media node answered its offer.
            waitFor("the media node's answer") { compose.onAllNodesWithTag("answered").fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithTag("callError").fetchSemanticsNodes().isNotEmpty() }
            val failed = compose.onAllNodesWithTag("callError").fetchSemanticsNodes()
            check(failed.isEmpty(), "the call failed: " + failed.joinToString { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString().orEmpty() })
            // The title with the time in the call and how many are in it; oneself small.
            compose.onNodeWithTag("callTitle").assertTextContains("phone-calls", substring = true)
            waitFor("the call's time") { compose.onAllNodesWithTag("callElapsed").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("callElapsed").assertTextContains(":", substring = true)
            compose.onNodeWithTag("callPeople").assertTextEquals("1 person")
            compose.onNodeWithTag("selfView").assertExists()
            // Two more of the owner's devices join: one large, one in the strip.
            val others = (0 until 2).map {
                val (s, joined) = api(server, session, "POST", "/calls/rooms/$roomId/join", "{}")
                check(s == 200, "another device in the call: $joined")
                org.json.JSONObject(joined).getString("session")
            }
            waitFor("the one large") { compose.onAllNodesWithTag("speakerTile").fetchSemanticsNodes().isNotEmpty() }
            waitFor("the strip") { compose.onAllNodesWithTag("callStrip").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("mute").performClick()
            compose.onNodeWithTag("hangUp").performClick()

            // Calls: the call going on (the other devices are still in it) and the rooms to call in.
            for (s in others) api(server, session, "POST", "/calls/sessions/$s/state", """{"muted":true,"camera":false}""")
            backTo("the tab bar") { compose.onAllNodesWithTag("tab-calls").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("tab-calls").performClick()
            waitFor("the room to call in") { compose.onAllNodesWithTag("callRoom-$roomId").fetchSemanticsNodes().isNotEmpty() }
            waitFor("the call going on") { compose.onAllNodesWithTag("liveCall-$roomId").fetchSemanticsNodes().isNotEmpty() }
            for (s in others) api(server, session, "POST", "/calls/sessions/$s/leave", "{}")
            // Drive: a document opens from More and stays open while the app
            // around it refreshes (on iPhone it once reopened itself in a
            // loop, losing what was typed); then the comment is sent.
            val (sd, madeDoc) = api(server, session, "POST", "/docs/documents", """{"parent":"","name":"Site visit notes"}""")
            check(sd == 200, "the document: $sd $madeDoc")
            compose.onNodeWithTag("tab-more").performClick()
            compose.onNodeWithTag("drive").performClick()
            waitFor("the document in Drive") { compose.onAllNodesWithText("Site visit notes").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Site visit notes").performClick()
            waitFor("the document opened") { compose.onAllNodesWithTag("docComment").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("docComment").performTextInput("Check the north wall")
            Thread.sleep(12_000)
            compose.onNodeWithTag("docComment").assertTextContains("Check the north wall")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            compose.onNodeWithTag("docSend").assertIsDisplayed().performClick()
            // Sent: the box is empty again and the comment is in the list.
            waitFor("the comment sent") {
                compose.onAllNodesWithTag("docCommentItem").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodes(hasText("Check the north wall") and !hasTestTag("docComment")).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    /** S2.4: the IT administrator fixes the two failed mailbox imports from the phone. */
    @Test fun anAdministratorFixesImports() {
        val server = args.getString("ortusServer").orEmpty()
        val code = args.getString("ortusAdminCode").orEmpty()
        val passwords = args.getString("ortusImportPasswords").orEmpty()
        val owner = args.getString("ortusOwnerSession").orEmpty()
        need(server, code, passwords, owner)
        val right = passwords.split(",").associate { it.substringBefore("=") to it.substringAfter("=") }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, MainActivity::class.java).putExtra("reset", true).putExtra("server", server).putExtra("code", code)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the join screen") { compose.onAllNodesWithText("Continue").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Continue").performClick()
            waitFor("the welcome screen") { compose.onAllNodesWithTag("makeKey").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("makeKey").performClick()
            waitFor("the tab bar after making the key") { compose.onAllNodesWithTag("tab-more").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("tab-more").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Admin").fetchSemanticsNodes().isNotEmpty() }
            // Opens Admin until it shows what is wanted (the list loads once per opening).
            fun admin(until: () -> Boolean): Boolean {
                for (i in 0 until 12) {
                    compose.onNodeWithText("Admin").performClick()
                    if (runCatching { compose.waitUntil(5_000) { until() } }.isSuccess) return true
                    androidx.test.espresso.Espresso.pressBack()
                }
                return false
            }
            // Both imports fail on their own.
            check(admin { compose.onAllNodesWithText("2 mailboxes failed").fetchSemanticsNodes().isNotEmpty() }, "two failures")
            compose.onNodeWithTag("askOwners").performClick()
            compose.waitUntil(20_000) { compose.onAllNodesWithText("The owners have a reconnect link in their inbox.").fetchSemanticsNodes().isNotEmpty() }
            // He puts in the right passwords and retries both.
            for (login in right.keys.sorted()) {
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("password-$login").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("password-$login").performScrollTo().performTextInput(right.getValue(login))
                compose.onNodeWithTag("retry-$login").performScrollTo().performClick()
                compose.waitUntil(20_000) { compose.onAllNodesWithText("Trying again.").fetchSemanticsNodes().isNotEmpty() }
            }
            // Both copy: nothing fails again (a wrong password fails in seconds).
            androidx.test.espresso.Espresso.pressBack()
            check(admin { compose.onAllNodesWithText("All systems normal").fetchSemanticsNodes().isNotEmpty() }, "the imports still fail")
            // And the mail came: both accounts copied, each with its old
            // mail (asked of the server, as the owner). An import that
            // failed again would stay failed, never done.
            val copied = "olha.old@ministry.example:done:1,petro.old@ministry.example:done:1"
            var states = ""
            for (i in 0 until 90) {
                states = importStates(server, owner)
                if (states == copied) break
                Thread.sleep(1000)
            }
            check(states == copied, "the imports: $states")
            // Once copied, Admin says so too.
            androidx.test.espresso.Espresso.pressBack()
            check(admin { compose.onAllNodesWithText("All systems normal").fetchSemanticsNodes().isNotEmpty() }, "an import failed again")
        }
    }

    /**
     * The first screen in Arabic: the app set to Arabic (per-app language),
     * its title in Arabic sits against the right edge, the start in RTL.
     */
    @Test fun joinScreenInArabic() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val locales = context.getSystemService(android.app.LocaleManager::class.java)
        // The app's language reaches its process a moment later: the screen
        // is launched in Arabic (not made again in it under the test), and
        // the next test's screen is not made again when English comes back.
        val language = { context.resources.configuration.locales[0].language }
        fun languageIs(ar: Boolean) {
            val until = android.os.SystemClock.uptimeMillis() + 10_000
            while ((language() == "ar") != ar && android.os.SystemClock.uptimeMillis() < until) android.os.SystemClock.sleep(20)
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { locales.applicationLocales = android.os.LocaleList.forLanguageTags("ar") }
        languageIs(true)
        try {
            val intent = Intent(context, MainActivity::class.java).putExtra("reset", true)
            ActivityScenario.launch<MainActivity>(intent).use {
                val title = compose.onNodeWithText("انضم إلى مؤسستك").assertExists().fetchSemanticsNode()
                val root = compose.onRoot().fetchSemanticsNode()
                val gapEnd = root.boundsInRoot.right - title.boundsInRoot.right
                val gapStart = title.boundsInRoot.left - root.boundsInRoot.left
                check(gapEnd < gapStart, "the title is not at the right: start gap $gapStart, end gap $gapEnd")
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { locales.applicationLocales = android.os.LocaleList.getEmptyLocaleList() }
            languageIs(false)
        }
    }
}
