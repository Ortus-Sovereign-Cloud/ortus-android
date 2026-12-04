package cc.ortus.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ortus.kit.CallClock
import cc.ortus.kit.LiveCall
import cc.ortus.kit.Room
import cc.ortus.kit.Rooms
import cc.ortus.kit.liveCalls
import cc.ortus.kit.quickly
import cc.ortus.kit.rooms
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The clock now, every `step` ms while on screen (a call's time, the Now line). */
@Composable
fun ticking(step: Long = 1000): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(step) { while (true) { now = System.currentTimeMillis(); delay(step) } }
    return now
}

/** A small section heading, as the boards write them (upper case, muted). */
@Composable
fun SectionHeading(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp,
        modifier = modifier.padding(top = 14.dp, bottom = 4.dp).semantics { heading() })

/** A filled accent button (Join), at least 48 dp tall. */
@Composable
fun AccentButton(text: String, label: String, tag: String, action: () -> Unit) =
    Button(action, Modifier.heightIn(min = 48.dp).testTag(tag).semantics { contentDescription = label },
        shape = RoundedCornerShape(10.dp), colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Background),
        contentPadding = PaddingValues(horizontal = 14.dp)) { Text(text, fontWeight = FontWeight.SemiBold) }

/**
 * The Calls tab: the calls going on in one's rooms (join), then the rooms
 * to call in (an end-to-end room has no calls, as in the room). Each opens
 * the call screen.
 */
@Composable
fun CallsScreen(model: Model, open: (Place) -> Unit) {
    var live by remember { mutableStateOf<List<LiveCall>>(emptyList()) }
    var rooms by remember { mutableStateOf<Rooms?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    suspend fun load() {
        val c = model.client ?: return
        failure = model.loadList({ rooms != null }) { quickly({ c.rooms() }) { rooms = it } }
        // Calls going on (none said when the installation cannot be reached).
        runCatching { c.liveCalls() }.onSuccess { live = it }
    }
    LaunchedEffect(Unit) { load() }
    val callable = rooms?.rooms.orEmpty().filter { it.encrypted != true && it.state != "invite" }
    fun title(room: String, name: String?): String =
        rooms?.let { all -> all.rooms.firstOrNull { it.id == room }?.let { all.title(it) } } ?: name?.takeIf { it.isNotEmpty() } ?: room
    val now = ticking()
    LazyColumn(Modifier.fillMaxSize().testTag("calls"), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = barPadding())) {
        item { Text(stringResource(R.string.app_calls), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = Text1, modifier = Modifier.padding(vertical = 8.dp).semantics { heading() }) }
        item { ListStatus(failure, rooms != null && live.isEmpty() && callable.isEmpty(), R.string.calls_none) { scope.launch { load() } } }
        if (live.isNotEmpty()) item { SectionHeading(stringResource(R.string.calls_live)) }
        items(live, key = { "live-" + it.room }) { call ->
            val name = title(call.room, call.name)
            val people = call.people?.size ?: 0
            val room = rooms?.rooms?.firstOrNull { it.id == call.room } ?: Room(id = call.room, name = name, kind = call.kind ?: "channel")
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(Teal), contentAlignment = Alignment.Center) {
                    Icon(OrtusIcons.Video, contentDescription = null, tint = Background, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(name, color = Text1, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val clock = call.startedAt?.let { " · " + CallClock.elapsed((now - it) / 1000) } ?: ""
                    Text(pluralStringResource(R.plurals.people_count, people, people) + clock, color = Muted, fontSize = 13.sp)
                    call.people?.map { it.name }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }?.let {
                        Text(it.joinToString(", "), color = Text2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                AccentButton(stringResource(R.string.join_button), stringResource(R.string.join_call, name), "liveCall-" + call.room) { open(Place.Call(room, name)) }
            }
        }
        if (callable.isNotEmpty()) item { SectionHeading(stringResource(R.string.calls_rooms)) }
        items(callable, key = { "room-" + it.id }) { room ->
            val name = rooms!!.title(room)
            val label = stringResource(R.string.calls_callIn, name)
            Row(Modifier.testTag("callRoom-" + room.id).fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { open(Place.Call(room, name)) }
                .clearAndSetSemantics { contentDescription = label },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val direct = room.kind == "direct"
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(if (direct) Accent.copy(alpha = .85f) else Teal.copy(alpha = .16f)), contentAlignment = Alignment.Center) {
                    Text(if (direct) initials(name) else "#", color = if (direct) Background else Teal, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Text(name, color = Text1, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(OrtusIcons.Video, contentDescription = null, tint = Accent)
            }
        }
    }
}
