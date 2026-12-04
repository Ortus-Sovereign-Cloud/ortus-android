package cc.ortus.app

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ortus.kit.CATEGORIES
import cc.ortus.kit.DriveItem
import cc.ortus.kit.Email
import cc.ortus.kit.FOLDERS
import cc.ortus.kit.HitTarget
import cc.ortus.kit.Rooms
import cc.ortus.kit.Today
import cc.ortus.kit.inbox
import cc.ortus.kit.mailFolder
import cc.ortus.kit.quickly
import cc.ortus.kit.rooms
import cc.ortus.kit.today
import cc.ortus.kit.webAddress
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A span of time as words ("2 h", "1 h 30 min"), in the person's language. */
fun span(ms: Long): String {
    val minutes = maxOf(0L, ms / 60_000)
    val (h, m) = minutes / 60 to minutes % 60
    val format = MeasureFormat.getInstance(java.util.Locale.getDefault(), MeasureFormat.FormatWidth.SHORT)
    val parts = buildList {
        if (h > 0) add(Measure(h, MeasureUnit.HOUR))
        if (m > 0 || h == 0L) add(Measure(m, MeasureUnit.MINUTE))
    }
    return format.formatMeasures(*parts.toTypedArray())
}

private fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

/** "10:42" today, "Tue" this week, else "17 Nov". */
fun whenText(ms: Long?): String {
    if (ms == null || ms <= 0) return ""
    val d = day(ms)
    val today = LocalDate.now()
    val locale = java.util.Locale.getDefault()
    return when {
        d == today -> time(ms)
        d.isAfter(today.minusDays(7)) && !d.isAfter(today) -> java.text.SimpleDateFormat("EEE", locale).format(java.util.Date(ms))
        else -> java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMM"), locale).format(java.util.Date(ms))
    }
}

/** "14:00" today, else the day. */
fun dueText(ms: Long): String =
    if (day(ms) == LocalDate.now()) time(ms)
    else java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "dMMM"), java.util.Locale.getDefault()).format(java.util.Date(ms))

/** A mail's time as ms (JMAP gives it as text). */
val Email.at: Long? get() = runCatching { Instant.parse(receivedAt).toEpochMilli() }.getOrNull()

/** A pill of the board: lit when chosen (36 dp tall, its touch target 48). */
@Composable
fun Pill(text: String, on: Boolean, tag: String, action: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(Modifier.heightIn(min = 48.dp).selectable(on, role = Role.Tab, onClick = action).testTag(tag), contentAlignment = Alignment.Center) {
        Text(text, color = if (on) Background else Text2, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
            modifier = Modifier.heightIn(min = 36.dp).clip(shape).background(if (on) Text1 else androidx.compose.ui.graphics.Color.Transparent)
                .then(if (on) Modifier else Modifier.border(1.dp, Line, shape)).padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

/**
 * The app's screen for a place on the web (a Today item's, a search
 * result's), or null when only the web has one. A room is looked up,
 * never made from the path: an end-to-end room must stay locked.
 */
suspend fun place(t: HitTarget, title: String, mime: String? = null, rooms: suspend () -> Rooms?): Place? = when (t) {
    is HitTarget.Thread -> Place.Thread(t.id)
    is HitTarget.Room -> rooms()?.let { all -> all.rooms.find { it.id == t.id }?.let { Place.Channel(it, all.title(it)) } }
    is HitTarget.Folder -> Place.Folder(t.id, title)
    is HitTarget.File -> Place.Share(DriveItem(t.id, title, "file", mime = mime))
    is HitTarget.Doc -> Place.Doc(t.id)
    is HitTarget.Day -> Place.Day(t.at)
    HitTarget.Approvals -> Place.ForYou
    is HitTarget.Web -> null
}

/**
 * The Mail tab: "Needs you" (what waits for the person across apps, from
 * core's Today: approvals with their due time, mail to answer, mentions,
 * comments; each opens where it is, else its web page) or "Everything"
 * (the mail: the inbox's categories with their unread counts, the
 * folders, newest first with a preview). A call starting within two hours
 * is offered just above the tab bar.
 */
@Composable
fun InboxScreen(model: Model, open: (Place) -> Unit) {
    var needs by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    var today by remember { mutableStateOf<Today?>(null) }
    var todayFailure by remember { mutableStateOf<String?>(null) }
    var folder by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("inbox") }
    var category by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("important") }
    var emails by remember { mutableStateOf<List<Email>>(emptyList()) }
    var unread by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    suspend fun loadToday() {
        val c = model.client ?: return
        todayFailure = model.loadList({ today != null }) { quickly({ c.today() }) { today = it } }
    }
    LaunchedEffect(Unit) { loadToday() }
    LaunchedEffect(folder, category) {
        val c = model.client ?: return@LaunchedEffect
        runCatching {
            // The inbox by category; an installation without categories: the whole inbox.
            if (folder == "inbox") {
                runCatching { quickly({ c.inbox(category) }) { emails = it.emails; unread = it.unread } }
                    .onFailure { quickly({ c.mailFolder("inbox") }) { emails = it } }
            } else quickly({ c.mailFolder(folder) }) { emails = it }
        }
    }
    // Opens a waiting thing on the phone, or its page on the web.
    fun go(item: Today.Item) = scope.launch {
        val c = model.client ?: return@launch
        place(item.target, item.title) { runCatching { c.rooms() }.getOrNull() }?.let(open) ?: openWeb(context, c.webAddress(item.path))
    }
    val names = mapOf("inbox" to R.string.folder_inbox, "sent" to R.string.folder_sent, "archive" to R.string.folder_archive, "trash" to R.string.folder_trash)
    val sent = folder == "sent"
    val now = ticking(30_000)
    val joinable = today?.joinable(now)
    var bannerHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = barPadding(if (joinable != null) bannerHeight else 0.dp))) {
            item {
                Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (needs) R.string.inbox_title else names.getValue(folder)), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = Text1,
                        modifier = Modifier.weight(1f).semantics { heading() })
                    val write = stringResource(R.string.compose_title)
                    IconButton({ open(Place.Compose) }, Modifier.testTag("compose")) { Icon(OrtusIcons.Compose, contentDescription = write, tint = Text2) }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(stringResource(R.string.needs_pill, today?.needs?.size ?: 0), needs, "needsYou") { needs = true; scope.launch { loadToday() } }
                    Pill(stringResource(R.string.needs_everything), !needs, "everything") { needs = false }
                }
            }
            if (needs) {
                item { ListStatus(todayFailure, today?.needs?.isEmpty() == true, R.string.needs_empty, PaddingValues(20.dp)) { scope.launch { loadToday() } } }
                items(today?.needs.orEmpty(), key = { it.id }) { item ->
                    val preview = if (item.kind == "mail") (item.target as? HitTarget.Thread)?.let { t -> emails.firstOrNull { it.threadId == t.id }?.preview } else null
                    NeedRow(item, preview) { go(item) }
                }
            } else {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FOLDERS.forEach { f ->
                            FilterChip(selected = f == folder, onClick = { if (f != folder) { emails = emptyList(); folder = f } }, label = { Text(stringResource(names.getValue(f))) },
                                modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                }
                if (folder == "inbox") item {
                    val cats = mapOf("important" to R.string.inbox_important, "other" to R.string.inbox_other, "feeds" to R.string.inbox_feeds)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CATEGORIES.forEach { c ->
                            val n = unread[c] ?: 0
                            Pill(stringResource(cats.getValue(c)) + if (n > 0) " $n" else "", c == category, "category-$c") { if (c != category) { emails = emptyList(); category = c } }
                        }
                    }
                }
                model.mailNote?.let { n -> item { Text(n, color = Muted, modifier = Modifier.padding(horizontal = 20.dp).testTag("note")) } }
                if (emails.isEmpty()) item { Text(stringResource(R.string.inbox_empty), color = Muted, modifier = Modifier.padding(20.dp)) }
                items(emails, key = { it.id }) { e -> MailRow(e, sent) { open(Place.Thread(e.threadId)) } }
            }
        }
        joinable?.let { next ->
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = barPadding()).padding(horizontal = 16.dp)
                .onSizeChanged { bannerHeight = with(density) { it.height.toDp() } + 10.dp }) {
                JoinBanner(next, now) { next.callRoom?.let { room -> open(Place.Call(cc.ortus.kit.Room(id = room, name = next.title, kind = "channel"), next.title)) } }
            }
        }
    }
}

/** A letter disc in a kind's colour (the boards' avatars). */
@Composable
fun Initials(name: String, tint: androidx.compose.ui.graphics.Color, size: Int = 40, round: Boolean = true) =
    Box(Modifier.size(size.dp).clip(if (round) CircleShape else RoundedCornerShape(10.dp)).background(tint.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
        Text(initials(name.trim('#', '“', '”', '"', ' ')), color = tint, fontWeight = FontWeight.SemiBold, fontSize = (size * 0.33).sp)
    }

/** One mail: who (in Sent: whom it went to, and how its delivery goes), when, the subject and its first words. */
@Composable
private fun MailRow(e: Email, sent: Boolean, open: () -> Unit) {
    val who = if (sent) e.recipients else e.sender
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Initials(who, Accent)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(who, color = Text1, fontSize = 15.sp, fontWeight = if (e.unread && !sent) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (sent) e.deliveryState?.let { state ->
                    Text(stringResource(if (state == "failed") R.string.delivery_failed else R.string.delivery_trying), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        color = if (state == "failed") Red else Orange)
                }
                Text(whenText(e.at), color = Muted, fontSize = 13.sp)
            }
            Text(e.subject, color = Text1, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            e.preview?.takeIf { it.isNotBlank() }?.let { Text(it, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/**
 * One thing that needs the person, as the board shows it: who or where
 * first (with the due time in orange, else when), then what, then a
 * preview or quote.
 */
@Composable
private fun NeedRow(item: Today.Item, preview: String?, open: () -> Unit) {
    val sign = stringResource(R.string.needs_sign, item.title)
    val approve = stringResource(R.string.needs_approve, item.title)
    val n = (item.count ?: 1).toInt()
    val comments = pluralStringResource(R.plurals.needs_comments, n, n)
    val (first, second, third) = when (item.kind) {
        "approval", "review" -> {
            val what = if (item.kind == "review") sign else approve
            if (item.detail.isEmpty()) Triple(item.title, null, what) else Triple(item.detail, what, null)
        }
        "mail" -> if (item.detail.isEmpty()) Triple(item.title, null, preview) else Triple(item.detail, item.title, preview)
        "mention" -> item.placeAndWho.let { (where, who) -> Triple(where ?: who, if (where == null) null else who, item.title) }
        "comments" -> Triple(item.title, comments, null)
        else -> Triple(item.title, item.detail.takeIf { it.isNotEmpty() }, null)
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 20.dp, vertical = 12.dp).testTag("need-" + item.kind), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Initials(first, kindColor(item.kind))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(first, color = Text1, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                when {
                    item.due != null -> Text(stringResource(R.string.needs_due, dueText(item.due!!)), color = Orange, fontSize = 13.sp)
                    item.at > 0 -> Text(whenText(item.at), color = Muted, fontSize = 13.sp)
                }
            }
            second?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Text1, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            third?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** "In 1 h 8 min · Client review · Join", just above the tab bar. */
@Composable
fun JoinBanner(next: Today.Next, now: Long, join: () -> Unit) {
    val minutes = Today.minutes(next.start, now)
    val startsIn = if (minutes == 0) stringResource(R.string.join_now) else stringResource(R.string.join_in, span(minutes * 60_000L))
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(BannerGround.copy(alpha = .92f)).border(1.dp, Accent.copy(alpha = .35f), shape)
        .padding(horizontal = 14.dp, vertical = 10.dp).testTag("joinBanner"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(startsIn, color = AccentText, fontSize = 13.sp)
            Text(next.title, color = Text1, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AccentButton(stringResource(R.string.join_button), stringResource(R.string.join_call, next.title), "joinCall", join)
    }
}
