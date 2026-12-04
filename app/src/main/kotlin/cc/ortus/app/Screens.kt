package cc.ortus.app

import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable

import androidx.compose.ui.semantics.contentDescription

import cc.ortus.kit.quickly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ortus.kit.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.put
import java.text.DateFormat
import java.util.Date

/** Where a tab has gone: a thread, a room, a folder, a document, … */
sealed class Place {
    data class Thread(val id: String) : Place()
    data class Channel(val room: Room, val title: String) : Place()
    /** One thread of a room: the message it answers (`root`) and its replies. */
    data class ChatThread(val room: Room, val title: String, val root: String) : Place()
    data class Folder(val id: String?, val title: String) : Place()
    data class Share(val item: DriveItem) : Place()
    data class Doc(val id: String) : Place()
    data object Compose : Place()
    data class Call(val room: Room, val title: String) : Place()
    /** The calendar on a given day (an event found by search). */
    data class Day(val at: Long) : Place()
    data object ForYou : Place()
    data object Notifications : Place()
    data object Search : Place()
    data object Admin : Place()
}

/**
 * A place as text, for the screen's saved state: the system makes the
 * screen again (a configuration change it does not leave to the app, or
 * the app ended in the background) and the person is where they were.
 */
fun Place.saved(): String = kotlinx.serialization.json.buildJsonObject {
    fun room(r: Room) = put("room", json.encodeToJsonElement(Room.serializer(), r))
    when (val p = this@saved) {
        is Place.Thread -> { put("k", "thread"); put("id", p.id) }
        is Place.Channel -> { put("k", "channel"); room(p.room); put("title", p.title) }
        is Place.ChatThread -> { put("k", "chatThread"); room(p.room); put("title", p.title); put("root", p.root) }
        is Place.Folder -> { put("k", "folder"); put("id", p.id); put("title", p.title) }
        is Place.Share -> { put("k", "share"); put("item", json.encodeToJsonElement(DriveItem.serializer(), p.item)) }
        is Place.Doc -> { put("k", "doc"); put("id", p.id) }
        Place.Compose -> put("k", "compose")
        // A call is not joined again by itself (after hours in the background, say).
        is Place.Call -> put("k", "call")
        is Place.Day -> { put("k", "day"); put("at", p.at) }
        Place.ForYou -> put("k", "forYou")
        Place.Notifications -> put("k", "notifications")
        Place.Search -> put("k", "search")
        Place.Admin -> put("k", "admin")
    }
}.toString()

/** The place [saved] wrote, or null (a call, or what this version does not know): never throws. */
fun restorePlace(text: String): Place? = runCatching {
    val o = json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
    fun s(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    fun room() = json.decodeFromJsonElement(Room.serializer(), o.getValue("room"))
    when (s("k")) {
        "thread" -> Place.Thread(s("id")!!)
        "channel" -> Place.Channel(room(), s("title")!!)
        "chatThread" -> Place.ChatThread(room(), s("title")!!, s("root")!!)
        "folder" -> Place.Folder(s("id"), s("title")!!)
        "share" -> Place.Share(json.decodeFromJsonElement(DriveItem.serializer(), o.getValue("item")))
        "doc" -> Place.Doc(s("id")!!)
        "compose" -> Place.Compose
        "day" -> Place.Day((o["at"] as kotlinx.serialization.json.JsonPrimitive).content.toLong())
        "forYou" -> Place.ForYou
        "notifications" -> Place.Notifications
        "search" -> Place.Search
        "admin" -> Place.Admin
        else -> null
    }
}.getOrNull()

/** Where a tab has gone, kept in the saved state (see [saved]). */
val PlacesSaver = androidx.compose.runtime.saveable.listSaver<androidx.compose.runtime.snapshots.SnapshotStateList<Place>, String>(
    save = { places -> places.map { it.saved() } },
    restore = { saved -> mutableStateListOf<Place>().apply { addAll(saved.mapNotNull(::restorePlace)) } },
)

fun initials(name: String): String = name.split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.ifEmpty { name.take(2) }.uppercase()
fun time(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

@Composable fun Avatar(name: String, size: Int = 40) =
    Surface(color = Accent.copy(alpha = .85f), shape = MaterialTheme.shapes.small, modifier = Modifier.size(size.dp)) {
        Box(contentAlignment = Alignment.Center) { Text(initials(name), color = Background, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
    }

@Composable fun Title(text: String) = Text(text, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Text1, modifier = Modifier.padding(16.dp))

@Composable
fun Tabs(model: Model) {
    var tab by model::tab
    // Kept when the screen is made again (the tab is kept by the activity).
    val stack = androidx.compose.runtime.saveable.rememberSaveable(saver = PlacesSaver) { mutableStateListOf<Place>() }
    LaunchedEffect(Unit) { model.refresh() }
    // Verifications by emoji, wherever one is in the app.
    Verifications(model)
    // The bell counts again when a push arrives (and once signed in).
    LaunchedEffect(Unit) { Pushes.arrived.collect { model.countUnread() } }
    // A call answered from its ringing: straight into it.
    LaunchedEffect(model.answered) {
        val (id, title) = model.answered ?: return@LaunchedEffect
        model.answered = null
        tab = 2
        stack.clear()
        stack.add(Place.Call(Room(id = id, name = title, kind = "channel"), title))
    }
    // Each place keeps what it saved (a search's words, the Mail tab's
    // folder) while another is on top of it, and each tab while another is open.
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    fun keyOf(i: Int, p: Place) = "$i " + p.saved()
    val open: (Place) -> Unit = { stack.add(it) }
    val back: () -> Unit = { stack.lastOrNull()?.let { holder.removeState(keyOf(stack.size - 1, it)) }; stack.removeLastOrNull() }
    androidx.activity.compose.BackHandler(enabled = stack.isNotEmpty()) { back() }
    val density = androidx.compose.ui.platform.LocalDensity.current
    // How much the floating bar covers (measured: the navigation bar under it, a large font).
    var barSpace by remember { mutableStateOf(0.dp) }
    Box(Modifier.fillMaxSize().background(Background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (model.offline || model.waiting > 0) {
                Text(if (model.waiting > 0) stringResource(R.string.offline_waiting, model.waiting) else stringResource(R.string.offline_banner), color = Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().background(Surface).padding(vertical = 6.dp).testTag("offline").semantics { liveRegion = LiveRegionMode.Polite },
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            val top = stack.lastOrNull()
            // The main screens: search and the bell at the top.
            if (top == null) TopActions(model.unread, search = { stack.add(Place.Search) }, notifications = { stack.add(Place.Notifications) })
            // A way back on every screen opened from a list (a call has its own
            // Leave, a room its own header, search its Cancel).
            if (top != null && top !is Place.Call && top !is Place.Channel && top !is Place.ChatThread && top !is Place.Search) {
                IconButton(back, Modifier.testTag("back")) { Icon(OrtusIcons.Back, contentDescription = stringResource(R.string.back), tint = Text1) }
            }
            // A screen opened from a tab has the whole height (a room's
            // composer, a thread's reply), above the keyboard.
            Box(Modifier.weight(1f).fillMaxWidth().then(if (top == null) Modifier else Modifier.navigationBarsPadding().imePadding())) {
                CompositionLocalProvider(LocalBarSpace provides if (top == null) barSpace else 0.dp) {
                  holder.SaveableStateProvider(if (top == null) "tab $tab" else keyOf(stack.size - 1, top)) {
                    when (top) {
                        is Place.Thread -> ThreadScreen(model, top.id)
                        is Place.Channel -> ChannelScreen(model, top.room, top.title, open, back)
                        is Place.ChatThread -> ChatScreen(model, top.room, top.title, top.root, open, back)
                        is Place.Folder -> FolderScreen(model, top.id, top.title, open)
                        is Place.Share -> ShareScreen(model, top.item)
                        is Place.Doc -> DocScreen(model, top.id)
                        Place.Compose -> ComposeScreen(model, back)
                        is Place.Call -> CallScreen(model, top.room, top.title, back)
                        Place.ForYou -> ForYouScreen(model)
                        Place.Notifications -> NotificationsScreen(model)
                        Place.Search -> SearchScreen(model, open, back)
                        is Place.Day -> CalendarScreen(model, open, top.at)
                        Place.Admin -> AdminScreen(model)
                        null -> when (tab) {
                            0 -> InboxScreen(model, open)
                            1 -> ChatsScreen(model, open)
                            2 -> CallsScreen(model, open)
                            3 -> CalendarScreen(model, open)
                            else -> MoreScreen(model, open)
                        }
                    }
                  }
                }
            }
        }
        // The floating glass bar over a tab's first screen (its content scrolls under it).
        if (stack.isEmpty()) {
            FloatingTabBar(tab, { tab = it; stack.forEachIndexed { i, p -> holder.removeState(keyOf(i, p)) }; stack.clear() },
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
                    .onSizeChanged { barSpace = with(density) { it.height.toDp() } + 8.dp })
        }
    }
}

/**
 * The room a list's bottom needs on a tab's first screen: the floating
 * bar, the navigation bar under it and `extra` (what floats just above).
 */
@Composable
fun barPadding(extra: androidx.compose.ui.unit.Dp = 0.dp): androidx.compose.ui.unit.Dp {
    val bar = LocalBarSpace.current
    if (bar == 0.dp) return extra
    return bar + extra + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
}

@Composable
fun ThreadScreen(model: Model, id: String) {
    var emails by remember { mutableStateOf<List<Email>>(emptyList()) }
    var reply by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val sent = stringResource(R.string.thread_sent)
    suspend fun load() { runCatching { quickly({ model.client!!.thread(id) }) { emails = it } } }
    LaunchedEffect(id) { load() }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            emails.firstOrNull()?.let { item { Text(it.subject, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Text1) } }
            items(emails, key = { it.id }) { e ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Avatar(e.sender, 36); Text(e.sender, fontWeight = FontWeight.SemiBold, color = Text1) }
                    Text(e.ortusText ?: e.preview ?: "", color = Text1)
                    // How a message one sent is getting to each recipient outside.
                    e.ortusDelivery?.takeIf { it.isNotEmpty() }?.forEach { d ->
                        val to = d.recipient ?: ""
                        val (label, color) = when (d.state) {
                            "sent" -> stringResource(R.string.delivery_done, to) to Teal
                            "bounced" -> stringResource(R.string.delivery_notDone, to) to Red
                            "deferred" -> stringResource(R.string.delivery_retrying, to) to Orange
                            else -> stringResource(R.string.delivery_sendingTo, to) to Muted
                        }
                        Text(label, color = color, fontSize = 13.sp, modifier = Modifier.testTag("delivery"))
                    }
                    e.ortusInvite?.takeIf { it.method == "REQUEST" && !it.cancelled }?.let { inv ->
                        Surface(color = Surface, shape = MaterialTheme.shapes.medium) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(inv.summary, fontWeight = FontWeight.SemiBold, color = Text1)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(R.string.rsvp_yes to "accepted", R.string.rsvp_maybe to "tentative", R.string.rsvp_no to "declined").forEach { (l, v) ->
                                        OutlinedButton({ scope.launch { runCatching { model.client!!.rsvp(e, v) }; load() } }, Modifier.weight(1f)) { Text(stringResource(l)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        // What the reply did, beside the field (the list's end may be off screen).
        note?.let { Text(it, color = Muted, modifier = Modifier.padding(horizontal = 16.dp).testTag("note")) }
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(reply, { reply = it }, Modifier.weight(1f).testTag("reply"), placeholder = { Text(stringResource(R.string.thread_reply, emails.lastOrNull()?.sender ?: "")) })
            Button({ scope.launch {
                val last = emails.lastOrNull() ?: return@launch
                note = runCatching { model.client!!.reply(last, reply); reply = ""; sent }.getOrElse {
                    if (it is cc.ortus.kit.Queued) { reply = ""; model.queuedText() } else model.say(it)
                }
                load()
            } }, enabled = reply.isNotBlank(), modifier = Modifier.padding(start = 8.dp).testTag("send")) { Text(stringResource(R.string.thread_send)) }
        }
    }
}

@Composable
fun FolderScreen(model: Model, parent: String?, title: String, open: (Place) -> Unit) {
    // Another folder starts afresh: never one folder's rows under another's title.
    var items by remember(parent) { mutableStateOf<List<DriveItem>>(emptyList()) }
    var failure by remember(parent) { mutableStateOf<String?>(null) }
    var loaded by remember(parent) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    suspend fun load() {
        failure = model.loadList({ items.isNotEmpty() }) { items = model.client!!.folder(parent).items; loaded = true }
    }
    LaunchedEffect(parent) { load() }
    LazyColumn {
        item { Title(title) }
        item { ListStatus(failure, loaded && items.isEmpty(), R.string.drive_empty, PaddingValues(16.dp)) { scope.launch { load() } } }
        items(items, key = { it.id }) { i ->
            Row(Modifier.fillMaxWidth().clickable {
                open(when { i.kind == "folder" -> Place.Folder(i.id, i.name); i.mime == "application/vnd.ortus.doc" -> Place.Doc(i.id); else -> Place.Share(i) })
            }.padding(16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (i.kind == "folder") "📁" else "📄")
                Text(i.name, color = Text1, modifier = Modifier.weight(1f), maxLines = 1)
                i.label?.let { Text(it, color = Orange, fontSize = 12.sp) }
            }
        }
    }
}

@Composable
fun ShareScreen(model: Model, item: DriveItem) {
    var shares by remember { mutableStateOf<Shares?>(null) }
    var email by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    suspend fun load() { shares = runCatching { model.client!!.shares(item) }.getOrNull() }
    LaunchedEffect(item.id) { load() }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(item.name, fontWeight = FontWeight.Bold, color = Text1, fontSize = 18.sp)
        Text(stringResource(R.string.share_title), fontWeight = FontWeight.SemiBold, color = Text1, modifier = Modifier.semantics { heading() })
        ((shares?.people ?: emptyList()) + (shares?.outside ?: emptyList())).forEach { h -> Text("${h.name ?: h.email} · ${h.role ?: ""}", color = Text1) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(email, { email = it }, Modifier.weight(1f), label = { Text(stringResource(R.string.share_address)) })
            Button({ scope.launch { note = runCatching { model.client!!.share(item, email); email = ""; null }.getOrElse { model.say(it) }; load() } }, enabled = email.contains("@"), modifier = Modifier.padding(start = 8.dp)) { Text(stringResource(R.string.share_add)) }
        }
        Text(stringResource(R.string.share_link), fontWeight = FontWeight.SemiBold, color = Text1, modifier = Modifier.semantics { heading() })
        val url = shares?.link?.url
        if (url != null) Text(url, color = Accent, fontSize = 13.sp, maxLines = 1)
        else Button({ scope.launch { runCatching { model.client!!.makeLink(item) }; load() } }) { Text(stringResource(R.string.share_makeLink)) }
        note?.let { Text(it, color = Muted) }
    }
}

@Composable
fun DocScreen(model: Model, id: String) {
    var text by remember { mutableStateOf<DocText?>(null) }
    var comments by remember { mutableStateOf<List<DocComment>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(id) {
        text = runCatching { model.client!!.docText(id) }.getOrNull()
        comments = runCatching { model.client!!.comments(id) }.getOrDefault(emptyList())
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(text?.name ?: "", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Text1) }
            item { Text(text?.now ?: "", color = Text1) }
            if (comments.isNotEmpty()) item { Text(stringResource(R.string.doc_comments), fontWeight = FontWeight.SemiBold, color = Text1, modifier = Modifier.semantics { heading() }) }
            items(comments.filter { it.resolved != true }, key = { it.id }) { c -> Surface(color = Surface, shape = MaterialTheme.shapes.medium, modifier = Modifier.testTag("docCommentItem")) { Column(Modifier.padding(12.dp)) { Text(c.body, color = Text1); Text(c.author ?: "", color = Muted, fontSize = 12.sp) } } }
        }
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f).testTag("docComment"), placeholder = { Text(stringResource(R.string.doc_comment)) })
            Button({ scope.launch { comments = runCatching { model.client!!.comment(id, draft) }.getOrDefault(comments); draft = "" } }, enabled = draft.isNotBlank(), modifier = Modifier.padding(start = 8.dp).testTag("docSend")) { Text(stringResource(R.string.thread_send)) }
        }
    }
}

/** MobileMore: every app, and signing out. Drive is here (the tab bar has Calls in its place). */
@Composable
fun MoreScreen(model: Model, open: (Place) -> Unit) {
    val scope = rememberCoroutineScope()
    val drive = stringResource(R.string.app_drive)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = barPadding()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.tab_more), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = Text1, modifier = Modifier.padding(vertical = 8.dp).semantics { heading() })
        model.me?.let { Column(Modifier.padding(vertical = 8.dp)) { Text(it.name, fontWeight = FontWeight.SemiBold, color = Text1); Text(it.email, color = Muted, modifier = Modifier.testTag("me")) } }
        @Composable fun row(l: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, p: Place) =
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { open(p) }.testTag(tag), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(icon, contentDescription = null, tint = Text2, modifier = Modifier.size(22.dp))
                Text(stringResource(l), color = Text1, fontSize = 17.sp)
            }
        row(R.string.app_drive, OrtusIcons.Drive, "drive", Place.Folder(null, drive))
        // Tasks and approvals are switched off unless the installation turned them on.
        if ("tasks" in model.appsOn || "approvals" in model.appsOn) row(R.string.foryou_title, OrtusIcons.Doc, "foryou", Place.ForYou)
        row(R.string.notify_title, OrtusIcons.Bell, "notifications", Place.Notifications)
        row(R.string.search_title, OrtusIcons.Search, "moreSearch", Place.Search)
        if (model.me?.role == "admin" || model.me?.role == "owner") row(R.string.admin_title, OrtusIcons.Person, "admin", Place.Admin)
        TextButton({ scope.launch { model.signOut() } }, Modifier.heightIn(min = 48.dp).testTag("signOut")) { Text(stringResource(R.string.more_signOut), color = Red) }
    }
}

@Composable
fun ForYouScreen(model: Model) {
    var reviews by remember { mutableStateOf<List<Review>>(emptyList()) }
    var tasks by remember { mutableStateOf<List<WorkTask>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    var reviewsFailure by remember { mutableStateOf<String?>(null) }
    var tasksFailure by remember { mutableStateOf<String?>(null) }
    var reviewsLoaded by remember { mutableStateOf(false) }
    var tasksLoaded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val signed = stringResource(R.string.foryou_signed); val done = stringResource(R.string.foryou_done); val sentBack = stringResource(R.string.foryou_sentBackComment)
    suspend fun load() {
        // Each list says for itself whether it loaded.
        reviewsFailure = model.loadList({ reviews.isNotEmpty() }) { reviews = model.client!!.waitingReviews(); reviewsLoaded = true }
        tasksFailure = model.loadList({ tasks.isNotEmpty() }) { tasks = model.client!!.myTasks(); tasksLoaded = true }
    }
    LaunchedEffect(Unit) { load() }
    LazyColumn(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(stringResource(R.string.foryou_title), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Text1) }
        note?.let { item { Text(it, color = Muted, modifier = Modifier.testTag("note")) } }
        if (reviewsFailure != null || (reviewsLoaded && reviews.isEmpty())) item { ListStatus(reviewsFailure, reviewsLoaded && reviews.isEmpty(), R.string.foryou_nothing) { scope.launch { load() } } }
        items(reviews, key = { it.id }) { r ->
            Surface(color = Surface, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(if (r.signs) R.string.foryou_sign else R.string.foryou_approve), color = Orange, fontSize = 12.sp)
                    Text(r.name ?: "", fontWeight = FontWeight.SemiBold, color = Text1)
                    r.current?.let { Text(stringResource(R.string.foryou_step, it.n, r.steps.size), color = Muted, fontSize = 14.sp) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ scope.launch { note = runCatching { model.client!!.decide(r, false, sentBack); done }.getOrElse { model.say(it) }; load() } }, Modifier.weight(1f)) { Text(stringResource(R.string.foryou_sendBack)) }
                        Button({ scope.launch {
                            note = runCatching { if (r.signs) model.signInWithKey(); model.client!!.decide(r, true, ""); if (r.signs) signed else done }.getOrElse { model.say(it) }
                            load()
                        } }, Modifier.weight(1f).testTag("decide")) { Text(stringResource(if (r.signs) R.string.foryou_signWithKey else R.string.foryou_approveButton)) }
                    }
                }
            }
        }
        item { Text(stringResource(R.string.foryou_tasks, tasks.count { !it.done }), fontWeight = FontWeight.SemiBold, color = Text1, modifier = Modifier.semantics { heading() }) }
        if (tasksFailure != null || (tasksLoaded && tasks.isEmpty())) item { ListStatus(tasksFailure, tasksLoaded && tasks.isEmpty(), R.string.foryou_noTasks) { scope.launch { load() } } }
        items(tasks, key = { it.id }) { t ->
            Row(Modifier.fillMaxWidth().toggleable(t.done, role = Role.Checkbox) { scope.launch { runCatching { model.client!!.setDone(t, !t.done) }; load() } }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(t.done, null)
                Column { Text(t.title, color = Text1); t.projectName?.let { Text(it, color = Muted, fontSize = 12.sp) } }
            }
        }
    }
}

@Composable
fun NotificationsScreen(model: Model) {
    var items by remember { mutableStateOf<List<Notice>>(emptyList()) }
    var failure by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    suspend fun load() {
        failure = model.loadList({ items.isNotEmpty() }) { items = model.client!!.notices(); loaded = true }
    }
    LaunchedEffect(Unit) {
        load()
        // Read now: the bell's badge goes (counted again, as others may have come).
        if (failure == null) runCatching { model.client!!.markNoticesRead() }.onSuccess { model.unread = 0; model.countUnread() }
    }
    LazyColumn(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(stringResource(R.string.notify_title), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Text1) }
        if (failure != null || (loaded && items.isEmpty())) item { ListStatus(failure, loaded && items.isEmpty(), R.string.notify_empty) { scope.launch { load() } } }
        items(items, key = { it.id }) { n ->
            Column { Text(n.title, color = Text1, fontWeight = if (n.read) FontWeight.Normal else FontWeight.SemiBold); n.detail?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Muted, fontSize = 14.sp) } }
        }
    }
}

@Composable
fun AdminScreen(model: Model) {
    var imports by remember { mutableStateOf<List<MailImport>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    val passwords = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()
    val asked = stringResource(R.string.admin_asked); val retrying = stringResource(R.string.admin_retrying); val invited = stringResource(R.string.admin_invited)
    var failure by remember { mutableStateOf<String?>(null) }
    suspend fun load() { failure = model.loadList({ imports.isNotEmpty() }) { imports = model.client!!.imports() } }
    LaunchedEffect(Unit) { load() }
    val failed = imports.flatMap { it.accounts }.filter { it.failed }
    // What an action did stays in sight below the list (a retry far down
    // would scroll a note in the list away), and it is read out.
    Column(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(stringResource(R.string.admin_title), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Text1) }
        if (failure != null) item { ListStatus(failure, false, R.string.admin_normal) { scope.launch { load() } } }
        else item { Text(stringResource(if (failed.isEmpty()) R.string.admin_normal else R.string.admin_needs), fontWeight = FontWeight.SemiBold, color = Text1, modifier = Modifier.semantics { heading() }) }
        // What the last action did, where it is seen (not under the list).
        if (failed.isNotEmpty()) {
            item { Text(pluralStringResource(R.plurals.admin_failed, failed.size, failed.size), color = Text1) }
            item { Button({ scope.launch { note = runCatching { model.client!!.askOwners(failed); asked }.getOrElse { model.say(it) }; load() } }, Modifier.testTag("askOwners")) { Text(stringResource(R.string.admin_askOwners)) } }
            items(failed, key = { it.id }) { a ->
                Column {
                    Text(a.login, color = Text1); Text(a.error ?: "", color = Orange, fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(passwords[a.id] ?: "", { passwords[a.id] = it }, Modifier.weight(1f).testTag("password-${a.login}"), label = { Text(stringResource(R.string.admin_newPassword)) },
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                        Button({ scope.launch { note = runCatching { model.client!!.retry(a, passwords[a.id] ?: ""); retrying }.getOrElse { model.say(it) }; load() } }, Modifier.padding(start = 8.dp).testTag("retry-${a.login}")) { Text(stringResource(R.string.admin_retry)) }
                    }
                }
            }
        }
        item { Text(stringResource(R.string.admin_invite), fontWeight = FontWeight.SemiBold, color = Text1, modifier = Modifier.semantics { heading() }) }
        item { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.admin_name)) }) }
        item { OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.share_address)) }) }
        item { Button({ scope.launch { note = runCatching { model.client!!.invite(name, email); name = ""; email = ""; invited }.getOrElse { model.say(it) } } }, enabled = name.isNotBlank() && email.contains("@")) { Text(stringResource(R.string.admin_inviteButton)) } }
    }
    note?.let { Text(it, color = Muted, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag("note").semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}


/** MobileCompose: a new message. To with suggestions as one types, From when one has more than one address, Subject and text. */
@Composable
fun ComposeScreen(model: Model, done: () -> Unit) {
    var identities by remember { mutableStateOf<List<Identity>?>(null) }
    var from by remember { mutableStateOf<Identity?>(null) }
    val to = remember { mutableStateListOf<String>() }
    var typed by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<Suggestion>>(emptyList()) }
    var subject by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val sentText = stringResource(R.string.thread_sent)
    fun address(s: String) = s.trim().let { a -> a.indexOf('@') > 0 && a.substringAfter('@').contains('.') && ' ' !in a }
    fun add(s: String) { val a = s.trim().lowercase(); if (address(a) && a !in to) to.add(a); typed = ""; suggestions = emptyList() }
    LaunchedEffect(Unit) {
        val found = runCatching { model.client!!.identities() }.getOrDefault(emptyList())
        identities = found
        from = found.firstOrNull()
    }
    LaunchedEffect(typed) {
        val q = typed.trim()
        suggestions = if (q.length < 2) emptyList() else runCatching { model.client!!.suggest(q) }.getOrDefault(emptyList()).filter { it.email.lowercase() !in to }.take(5)
    }
    Column(Modifier.fillMaxSize()) {
            // Cancel and Send at the top, outside the list: neither the
            // keyboard nor the list's scrolling ever takes them away (nor
            // what a failed send says).
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.compose_title), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Text1, modifier = Modifier.weight(1f))
                OutlinedButton(done) { Text(stringResource(R.string.compose_cancel)) }
                Button({
                    if (address(typed)) add(typed)
                    val id = from ?: return@Button
                    sending = true
                    scope.launch {
                        runCatching { model.client!!.send(id, to.toList(), subject, text) }
                            .onSuccess { model.mailNote = sentText; done() }
                            .onFailure { if (it is cc.ortus.kit.Queued) { model.mailNote = model.queuedText(); done() } else error = model.say(it) }
                        sending = false
                    }
                }, enabled = !sending && from != null && (to.isNotEmpty() || address(typed)), modifier = Modifier.testTag("sendMessage")) { Text(stringResource(R.string.compose_send)) }
            }
            error?.let { e -> Text(e, color = Red, modifier = Modifier.padding(horizontal = 16.dp).testTag("error").semantics { liveRegion = LiveRegionMode.Polite }) }
    LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (identities?.isEmpty() == true) item { Text(stringResource(R.string.compose_noAddress), color = Red, modifier = Modifier.testTag("noAddress")) }
        identities?.takeIf { it.size > 1 }?.let { list ->
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.compose_from), color = Muted)
                    list.forEach { i -> FilterChip(selected = from?.id == i.id, onClick = { from = i }, label = { Text(i.email) }) }
                }
            }
        }
        items(to.toList(), key = { it }) { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(a, color = Text1, modifier = Modifier.weight(1f))
                val removeLabel = stringResource(R.string.compose_remove, a)
                TextButton({ to.remove(a) }, Modifier.semantics { contentDescription = removeLabel }) { Text("×") }
            }
        }
        item {
            OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth().testTag("to"), label = { Text(stringResource(R.string.compose_to)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next), keyboardActions = KeyboardActions(onNext = { add(typed) }))
        }
        items(suggestions, key = { "s-" + it.email }) { p ->
            Column(Modifier.fillMaxWidth().clickable { add(p.email) }.padding(vertical = 6.dp)) {
                Text(p.shown, color = Text1)
                Text(p.email, color = Muted, fontSize = 12.sp)
            }
        }
        item { OutlinedTextField(subject, { subject = it }, Modifier.fillMaxWidth().testTag("subject"), label = { Text(stringResource(R.string.compose_subject)) }, singleLine = true) }
        item { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp).testTag("message"), label = { Text(stringResource(R.string.compose_message)) }) }
    }
    }
}
