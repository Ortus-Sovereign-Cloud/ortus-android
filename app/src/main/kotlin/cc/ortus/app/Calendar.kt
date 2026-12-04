package cc.ortus.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ortus.kit.DaySummary
import cc.ortus.kit.Event
import cc.ortus.kit.Room
import cc.ortus.kit.addEvent
import cc.ortus.kit.addresses
import cc.ortus.kit.answer
import cc.ortus.kit.events
import cc.ortus.kit.quickly
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields

private val zone: ZoneId get() = ZoneId.systemDefault()
private fun LocalDate.ms(): Long = atStartOfDay(zone).toInstant().toEpochMilli()
private fun dateOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

/** What a kind of event is called. */
@Composable
fun kindName(kind: String): String = stringResource(when (kind) {
    "focus" -> R.string.kind_focus
    "deadline" -> R.string.kind_deadline
    "room" -> R.string.kind_room
    else -> R.string.kind_meeting
})

/**
 * MobileCalendar: the day's weekday, its date with the meetings and the
 * focus time left; This week and New event; the week as a strip of days;
 * the day as a timeline in time order, Now marked, each event coloured by
 * its kind (meetings accent, focus lime, deadlines orange, rooms teal),
 * past ones done, Join for an event's call, invitations to answer.
 */
@Composable
fun CalendarScreen(model: Model, open: (Place) -> Unit, at: Long? = null) {
    // Today, or the day of the event a search found.
    var day by androidx.compose.runtime.saveable.rememberSaveable { mutableLongStateOf((at?.let(::dateOf) ?: LocalDate.now()).ms()) }
    var events by remember { mutableStateOf<List<Event>>(emptyList()) }
    var failure by remember { mutableStateOf<String?>(null) }
    var creating by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var week by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val date = dateOf(day)
    suspend fun load() {
        val c = model.client ?: return
        val from = day
        failure = model.loadList({ events.isNotEmpty() }) { quickly({ c.events(from, date.plusDays(1).ms()) }) { events = it } }
    }
    LaunchedEffect(day) { load() }
    val now = ticking(30_000)
    val locale = java.util.Locale.getDefault()
    val first = WeekFields.of(locale).firstDayOfWeek
    val days = (0L until 7L).map { date.with(TemporalAdjusters.previousOrSame(first)).plusDays(it) }
    if (creating) NewEventSheet(model, date, close = { creating = false }) { start -> day = dateOf(start).ms(); scope.launch { load() } }
    if (week) WeekSheet(model, days) { week = false }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = barPadding(72.dp)), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(date.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = Text1,
                    modifier = Modifier.semantics { heading() })
                val s = DaySummary.of(events, now)
                val parts = buildList {
                    add(date.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMM"), locale)))
                    add(pluralStringResource(R.plurals.calendar_meetings, s.meetings, s.meetings))
                    if (s.focusLeft >= 60_000) add(stringResource(R.string.calendar_focusLeft, span(s.focusLeft)))
                }
                Text(parts.joinToString(" · "), color = Muted, fontSize = 14.sp, modifier = Modifier.testTag("daySummary"))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ week = true }, Modifier.heightIn(min = 48.dp).testTag("thisWeek"), border = androidx.compose.foundation.BorderStroke(1.dp, Line)) {
                    Icon(OrtusIcons.Calendar, contentDescription = null, tint = Text2, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.calendar_thisWeek), color = Text2)
                }
                Spacer(Modifier.weight(1f))
                IconButton({ day = date.minusDays(1).ms() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.calendar_previous), tint = Text2) }
                IconButton({ day = date.plusDays(1).ms() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.calendar_next), tint = Text2) }
            }
            // The week as a strip of days, the day shown lit.
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                days.forEach { d ->
                    val chosen = d == date
                    val weekend = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
                    val label = d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale))
                    Column(Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp)).background(if (chosen) Accent else androidx.compose.ui.graphics.Color.Transparent)
                        .selectable(chosen, role = Role.Tab) { day = d.ms() }.clearAndSetSemantics { contentDescription = label },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(d.dayOfWeek.getDisplayName(TextStyle.NARROW_STANDALONE, locale), fontSize = 12.sp, color = if (chosen) Background else if (weekend) Muted else Text2,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
                        Text("${d.dayOfMonth}", fontSize = 15.sp, color = if (chosen) Background else if (weekend) Muted else Text1, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
            failure?.let { Text(it, color = Red, modifier = Modifier.testTag("listFailed")) }
            // The day in time order, Now before the first that has not started.
            val nowAt = if (date == LocalDate.now()) DaySummary.nowIndex(events, now) else -1
            events.forEachIndexed { i, e ->
                if (i == nowAt) NowLine(now)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (e.allDay == true) "" else time(e.start), color = Muted, fontSize = 12.sp, modifier = Modifier.width(48.dp).padding(top = 12.dp))
                    EventCard(e, now, answer = { a -> scope.launch { runCatching { model.client!!.answer(e, a) }; load() } }) { room ->
                        open(Place.Call(Room(id = room, name = e.summary, kind = "channel"), e.summary))
                    }
                }
            }
            if (nowAt >= 0 && nowAt == events.size) NowLine(now)
            if (events.isEmpty() && failure == null) Text(stringResource(R.string.calendar_free), color = Muted)
        }
        // New event, just above the tab bar.
        val add = stringResource(R.string.calendar_newEvent)
        FloatingActionButton({ creating = true }, Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = barPadding(16.dp)).testTag("newEvent").semantics { contentDescription = add },
            shape = RoundedCornerShape(18.dp), containerColor = Accent, contentColor = Background) {
            Icon(OrtusIcons.Add, contentDescription = null)
        }
    }
}

/** The red Now line, with the time. */
@Composable
private fun NowLine(now: Long) {
    val label = stringResource(R.string.calendar_now, time(now))
    Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = label }.testTag("nowLine"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(time(now), color = NowText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
        Box(Modifier.weight(1f).height(2.dp).clip(RoundedCornerShape(1.dp)).background(Red))
    }
}

/**
 * One event: its kind's colour, title, what it is, how long, done once
 * over, how many people or where; Join for its call; Yes, Maybe, No while
 * it waits for an answer.
 */
@Composable
fun EventCard(e: Event, now: Long, answer: (String) -> Unit, join: ((String) -> Unit)?) {
    val done = e.done(now)
    val tint = kindColor(e.kindName)
    val strong = e.callRoom != null && !done
    val detail = buildList {
        add(kindName(e.kindName))
        if (e.end > e.start && e.allDay != true) add(span(e.end - e.start))
        if (done) add(stringResource(R.string.calendar_done))
        if (e.people > 1) add(pluralStringResource(R.plurals.people_count, e.people, e.people))
        else e.location?.takeIf { it.isNotEmpty() }?.let { add(it) }
    }.joinToString(" · ")
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().alpha(if (done) .75f else 1f).clip(shape).background(tint.copy(alpha = if (strong) .14f else .1f))
        .border(1.dp, tint.copy(alpha = if (strong) .45f else .28f), shape).padding(12.dp).testTag("event"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(e.summary, color = Text1, fontSize = if (strong) 15.sp else 14.sp, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Medium)
                Text(detail, color = Text2, fontSize = 12.sp)
            }
            val room = e.callRoom
            if (room != null && !done && join != null) AccentButton(stringResource(R.string.join_button), stringResource(R.string.join_call, e.summary), "joinEvent") { join(room) }
        }
        if (e.waiting) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(R.string.rsvp_yes to "accepted", R.string.rsvp_maybe to "tentative", R.string.rsvp_no to "declined").forEach { (l, v) ->
                FilledTonalButton({ answer(v) }, Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = Surface2, contentColor = Text1)) { Text(stringResource(l), fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

/** This week: each day's events, in time order. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WeekSheet(model: Model, days: List<LocalDate>, close: () -> Unit) {
    var events by remember { mutableStateOf<List<Event>>(emptyList()) }
    LaunchedEffect(days.first()) { runCatching { quickly({ model.client!!.events(days.first().ms(), days.last().plusDays(1).ms()) }) { events = it } } }
    val locale = java.util.Locale.getDefault()
    ModalBottomSheet(close, containerColor = Surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.calendar_thisWeek), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Text1, modifier = Modifier.semantics { heading() })
            val now = System.currentTimeMillis()
            days.forEach { d ->
                SectionHeading(d.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale)))
                val those = events.filter { dateOf(it.start) == d || (it.allDay != true && dateOf(it.start) < d && it.end > d.ms()) }
                if (those.isEmpty()) Text(stringResource(R.string.calendar_free), color = Muted, fontSize = 13.sp)
                those.forEach { e ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(if (e.allDay == true) "" else time(e.start), color = Muted, fontSize = 12.sp, modifier = Modifier.width(48.dp).padding(top = 12.dp))
                        EventCard(e, now, answer = {}, join = null)
                    }
                }
            }
        }
    }
}

/** New event: title, kind, date, from, to, people (invited) and whether it has a call. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewEventSheet(model: Model, day: LocalDate, close: () -> Unit, saved: (Long) -> Unit) {
    val context = LocalContext.current
    // The next whole hour on the day shown today, else 9:00 on it.
    val first = remember {
        if (day == LocalDate.now()) LocalTime.now().withMinute(0).withSecond(0).withNano(0).plusHours(1).let { if (it.hour == 0) LocalTime.of(23, 0) else it }
        else LocalTime.of(9, 0)
    }
    var title by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("meeting") }
    var date by remember { mutableStateOf(day) }
    var from by remember { mutableStateOf(first) }
    var to by remember { mutableStateOf(if (first.hour == 23) LocalTime.of(23, 59) else first.plusHours(1)) }
    var people by remember { mutableStateOf("") }
    var call by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val bad = stringResource(R.string.event_badTimes)
    val locale = java.util.Locale.getDefault()
    val is24 = android.text.format.DateFormat.is24HourFormat(context)
    fun pickTime(t: LocalTime, set: (LocalTime) -> Unit) =
        android.app.TimePickerDialog(context, { _, h, m -> set(LocalTime.of(h, m)) }, t.hour, t.minute, is24).show()
    ModalBottomSheet(close, containerColor = Surface, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(close, Modifier.testTag("eventCancel")) { Text(stringResource(R.string.event_cancel)) }
                Text(stringResource(R.string.calendar_newEvent), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Text1, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f).semantics { heading() })
                TextButton({
                    val start = date.atTime(from).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val end = date.atTime(to).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    if (end <= start) { error = bad; return@TextButton }
                    busy = true
                    scope.launch {
                        runCatching { model.client!!.addEvent(title, start, end, kind, addresses(people), call) }
                            .onSuccess { saved(start); close() }
                            .onFailure { error = model.say(it) }
                        busy = false
                    }
                }, Modifier.testTag("eventSave"), enabled = title.isNotBlank() && !busy) { Text(stringResource(R.string.event_save), fontWeight = FontWeight.SemiBold) }
            }
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth().testTag("eventTitle"), label = { Text(stringResource(R.string.event_title)) }, singleLine = true)
            Text(stringResource(R.string.event_kind), color = Muted, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth().selectableGroup().testTag("eventKind"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Event.KINDS.forEach { k ->
                    FilterChip(k == kind, { kind = k }, label = { Text(kindName(k)) }, modifier = Modifier.heightIn(min = 48.dp),
                        leadingIcon = { Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(kindColor(k))) })
                }
            }
            @Composable fun field(label: Int, value: String, action: () -> Unit) =
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = action), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(label), color = Text1, modifier = Modifier.weight(1f))
                    Text(value, color = Accent)
                }
            field(R.string.event_date, date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))) {
                android.app.DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y, m + 1, d) }, date.year, date.monthValue - 1, date.dayOfMonth).show()
            }
            field(R.string.event_from, time(date.atTime(from).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())) {
                pickTime(from) { f -> val length = java.time.Duration.between(from, to); from = f; if (!to.isAfter(f)) to = f.plus(length).let { if (it.isAfter(f)) it else LocalTime.of(23, 59) } }
            }
            field(R.string.event_to, time(date.atTime(to).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())) { pickTime(to) { to = it } }
            OutlinedTextField(people, { people = it }, Modifier.fillMaxWidth().testTag("eventPeople"), label = { Text(stringResource(R.string.event_people)) },
                placeholder = { Text(stringResource(R.string.event_peopleHint)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(call, role = Role.Switch) { call = it }.testTag("eventCall"), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.event_call), color = Text1, modifier = Modifier.weight(1f))
                Switch(call, null)
            }
            error?.let { Text(it, color = Red, modifier = Modifier.testTag("eventError")) }
        }
    }
}
