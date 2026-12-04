package cc.ortus.app

import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.repeatOnLifecycle
import cc.ortus.kit.ChatDays
import cc.ortus.kit.ChatFile
import cc.ortus.kit.ChatMessage
import cc.ortus.kit.DriveItem
import cc.ortus.kit.Messages
import cc.ortus.kit.Room
import cc.ortus.kit.Rooms
import cc.ortus.kit.item
import cc.ortus.kit.messages
import cc.ortus.kit.quickly
import cc.ortus.kit.room
import cc.ortus.kit.rooms
import cc.ortus.kit.say
import cc.ortus.kit.sayFile
import cc.ortus.kit.thumbnail
import cc.ortus.kit.topFolder
import cc.ortus.kit.upload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun ChatsScreen(model: Model, open: (Place) -> Unit) {
    var data by remember { mutableStateOf<Rooms?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    suspend fun load() { failure = model.loadList({ data?.rooms?.isNotEmpty() == true }) { quickly({ model.client!!.rooms() }) { data = it; model.know(it.people); it.me?.let { me -> model.chatMe = me } } } }
    LaunchedEffect(Unit) { load() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = barPadding())) {
        item { Text(stringResource(R.string.app_chat), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = Text1, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() }) }
        item { ListStatus(failure, data?.rooms?.isEmpty() == true, R.string.chat_noRooms, PaddingValues(20.dp)) { scope.launch { load() } } }
        items(data?.rooms ?: emptyList(), key = { it.id }) { r ->
            val title = data!!.title(r)
            Row(Modifier.fillMaxWidth().clickable { open(Place.Channel(r, title)) }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (r.kind == "direct") Initials(title, Accent) else Initials("#", Teal, round = false)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(title, color = Text1, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (r.encrypted == true) Icon(OrtusIcons.Lock, contentDescription = stringResource(R.string.chat_e2e), tint = Teal, modifier = Modifier.size(14.dp))
                    }
                    r.topic?.takeIf { it.isNotBlank() }?.let { Text(it, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                if (r.federated == true) Text(stringResource(R.string.chat_external), color = Orange, fontSize = 12.sp)
                r.unread?.takeIf { it > 0 }?.let { Badge(containerColor = Accent, contentColor = Background) { Text("$it") } }
            }
        }
    }
}

@Composable
fun ChannelScreen(model: Model, room: Room, title: String, open: (Place) -> Unit, back: () -> Unit) = ChatScreen(model, room, title, null, open, back)

/** How often an open room or thread looks for new messages (while on screen). */
private const val CHAT_POLL_MS = 5_000L

/** "Today", "Yesterday" or the date, where a day starts among messages. */
@Composable
private fun DayDivider(at: Long) {
    val d = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    val label = when (d) {
        LocalDate.now() -> stringResource(R.string.chat_today)
        LocalDate.now().minusDays(1) -> stringResource(R.string.chat_yesterday)
        else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL).format(java.util.Date(at))
    }
    Text(label, color = Muted, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics { heading() }.testTag("dayDivider"))
}

/** A file's name and type as the phone has them (a content address from a picker). */
private fun nameAndType(context: android.content.Context, uri: Uri): Pair<String, String> {
    val name = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "file"
    return name to (context.contentResolver.getType(uri) ?: "application/octet-stream")
}

/**
 * A room, or one thread of it (`root`: the message it answers): the header
 * with its name, a lock when it is end-to-end and how many are in it;
 * messages by day, others' on the leading side with their name and time,
 * one's own as bubbles on the trailing side; Drive files in them (a
 * picture by its thumbnail, others by name and size); Attach (a photo or a
 * file, up into the person's Drive "Chat files", then into the room, as
 * the web does; never in an end-to-end room). Plain rooms as the server
 * gives them; end-to-end rooms opened and sealed on the phone (EndToEnd),
 * a message that cannot be opened said so (never its ciphertext), and
 * nothing sent in the clear. New messages are fetched every few seconds
 * while the screen is on and the app in front. Without the end-to-end
 * library (or its keys) a sealed room says to use a computer.
 */
@Composable
fun ChatScreen(model: Model, room: Room, title: String, root: String?, open: (Place) -> Unit, back: () -> Unit) {
    val sealed = room.encrypted == true
    var data by remember { mutableStateOf<Messages?>(null) }
    var texts by remember { mutableStateOf<Map<String, org.ortus.e2e.Opened?>>(emptyMap()) }
    var unavailable by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var unverified by remember { mutableStateOf<List<org.ortus.e2e.DeviceRef>>(emptyList()) }
    var people by remember { mutableStateOf<Int?>(null) }
    var uploading by remember { mutableStateOf<String?>(null) }
    var attaching by remember { mutableStateOf(false) }
    // An open dialog stays open when the screen is made again.
    var recovering by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var listing by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Who is not vouched for: read on opening, and after a verification or recovery.
    LaunchedEffect(room.id, model.trustChanged, sealed, model.chatMe) {
        val me = model.chatMe
        if (sealed && me != null) unverified = runCatching { model.endToEnd()!!.unverified(me, room.id) }.getOrDefault(emptyList())
    }
    // How many are in the room.
    LaunchedEffect(room.id) { runCatching { model.client!!.room(room.id) }.onSuccess { people = it.people } }
    suspend fun load() {
        val c = model.client ?: return
        try {
            if (!sealed) {
                // Who one is (one's own messages go on the other side).
                if (model.chatMe == null) runCatching { c.rooms().me }.getOrNull()?.let { model.chatMe = it }
                quickly({ c.messages(room.id, root) }) { data = it }
                return
            }
            val me = model.chatMe ?: c.rooms().me?.also { model.chatMe = it } ?: run { unavailable = true; return }
            val got = c.messages(room.id, root)
            texts = model.endToEnd()!!.read(me, room.id, got.messages)
            data = got
            model.know(got.people)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // No library on this phone (a LinkageError), or its keys cannot be made.
            if (sealed && (e is LinkageError || e is org.ortus.e2e.E2eException.Store)) unavailable = true
            else if (data == null) note = model.say(e)
        }
    }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(room.id, root) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) {
                load()
                kotlinx.coroutines.delay(CHAT_POLL_MS)
            }
        }
    }
    val folderName = stringResource(R.string.chat_filesFolder)
    // Up into the person's Drive ("Chat files"), then the file's message into the room.
    fun send(uri: Uri) = scope.launch {
        val c = model.client ?: return@launch
        if (sealed) return@launch
        val (name, type) = nameAndType(context, uri)
        uploading = name
        note = null
        try {
            val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
            val folder = c.topFolder(listOf(folderName, "Chat files").distinct())
            val id = c.upload(name, type, bytes, folder)
            c.sayFile(id, room.id, root)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            note = context.getString(R.string.chat_uploadFailed, name, model.say(e))
        }
        uploading = null
        load()
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { send(it) } }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { send(it) } }
    if (unavailable) {
        Column(Modifier.fillMaxSize()) {
            IconButton(back, Modifier.testTag("back")) { Icon(OrtusIcons.Back, contentDescription = stringResource(R.string.back), tint = Text1) }
            Column(Modifier.fillMaxSize().padding(24.dp).testTag("locked"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, fontWeight = FontWeight.Bold, color = Text1, fontSize = 18.sp, modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.chat_locked), color = Muted)
            }
        }
        return
    }
    val cannot = stringResource(R.string.chat_cannotOpen)
    val fromBackup = stringResource(R.string.chat_fromBackup)
    // A thread: its root first, then the replies; a room: the messages not in a thread.
    val shown = data?.messages?.filter { it.deleted != true && (if (root == null) it.thread == null else it.id == root || it.thread == root) } ?: emptyList()
    val starts = remember(shown) { ChatDays.starts(shown.map { it.at }) }
    val list = rememberLazyListState()
    // The newest in sight when they come.
    LaunchedEffect(shown.size) { if (shown.isNotEmpty()) list.scrollToItem(shown.size - 1) }
    if (recovering) RecoveryDialog(model) { recovering = false }
    if (listing && unverified.isNotEmpty()) UnverifiedDialog(model, unverified, data?.people ?: emptyMap()) { listing = false }
    Column(Modifier.fillMaxSize().testTag(if (root != null) "chatThread" else if (sealed) "sealedRoom" else "chatRoom")) {
        // The header: back, the name with a lock in an end-to-end room, how many are in it; the room's call.
        Column(Modifier.fillMaxWidth().background(Surface.copy(alpha = .8f))) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(back, Modifier.testTag("back")) { Icon(OrtusIcons.Back, contentDescription = stringResource(R.string.back), tint = Text2) }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (root != null) stringResource(R.string.chat_thread) else title, fontWeight = FontWeight.SemiBold, color = Text1, fontSize = 16.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).semantics { heading() })
                        if (sealed) Icon(OrtusIcons.Lock, contentDescription = stringResource(R.string.chat_e2e), tint = Teal, modifier = Modifier.size(14.dp).testTag("e2eLock"))
                    }
                    if (root != null) Text(title, color = Muted, fontSize = 12.sp, maxLines = 1)
                    else people?.let { n -> Text(pluralStringResource(R.plurals.people_count, n, n), color = Muted, fontSize = 12.sp, modifier = Modifier.testTag("roomPeople")) }
                }
                if (sealed && root == null) TextButton({ recovering = true }, Modifier.testTag("recoveryOpen")) { Text(stringResource(R.string.chat_recovery)) }
                // The room's call; an end-to-end room has none.
                if (root == null && !sealed) {
                    val start = stringResource(R.string.call_start)
                    IconButton({ open(Place.Call(room, title)) }, Modifier.testTag("call")) { Icon(OrtusIcons.Video, contentDescription = start, tint = Text2) }
                }
            }
            if (sealed && unverified.isNotEmpty()) Text("⚠ " + stringResource(R.string.chat_unverified, unverified.size), color = Orange, fontSize = 12.sp,
                modifier = Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.chat_unverifiedTitle)) { listing = true }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("unverified"))
            HorizontalDivider(color = GlassEdge)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(shown.size, key = { shown[it].id }) { i ->
                val m = shown[i]
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (i in starts) DayDivider(m.at)
                    Message(model, m, data?.people?.get(m.sender)?.name ?: m.sender, mine = model.chatMe != null && m.sender == model.chatMe,
                        body = if (sealed) texts[m.id]?.text else m.shownText, cannot = cannot, fromBackup = if (sealed && texts[m.id]?.fromBackup == true) fromBackup else null,
                        sealed = sealed, thread = if (root == null) ({ open(Place.ChatThread(room, title, m.id)) }) else null, open = open)
                }
            }
        }
        note?.let { Text(it, color = Muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp).testTag("chatNote").semantics { liveRegion = LiveRegionMode.Polite }) }
        uploading?.let { name ->
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).testTag("uploading").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Accent)
                Text(stringResource(R.string.chat_uploading, name), color = Muted, fontSize = 13.sp)
            }
        }
        // Attach (not in an end-to-end room: a file goes as a link, in the clear), the words, Send.
        Row(Modifier.fillMaxWidth().background(Surface.copy(alpha = .85f)).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!sealed) Box {
                val attach = stringResource(R.string.chat_attach)
                IconButton({ attaching = true }, Modifier.size(48.dp).clip(CircleShape).background(Surface2).testTag("attach"), enabled = uploading == null) {
                    Icon(OrtusIcons.Add, contentDescription = attach, tint = Text2)
                }
                DropdownMenu(attaching, { attaching = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.chat_attachPhoto)) }, {
                        attaching = false
                        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    }, leadingIcon = { Icon(OrtusIcons.Photo, contentDescription = null) }, modifier = Modifier.testTag("attachPhoto"))
                    DropdownMenuItem({ Text(stringResource(R.string.chat_attachFile)) }, {
                        attaching = false
                        pickFile.launch(arrayOf("*/*"))
                    }, leadingIcon = { Icon(OrtusIcons.Doc, contentDescription = null) }, modifier = Modifier.testTag("attachFile"))
                }
            }
            OutlinedTextField(text, { text = it }, Modifier.weight(1f).testTag("message"), shape = RoundedCornerShape(22.dp), maxLines = 5,
                placeholder = { Text(if (root != null) stringResource(R.string.chat_replyInThread) else stringResource(R.string.chat_message, title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Background, focusedContainerColor = Background, unfocusedBorderColor = Line))
            val sendLabel = stringResource(R.string.thread_send)
            FilledIconButton({ scope.launch {
                val said = text
                text = ""
                note = null
                try {
                    if (sealed) {
                        val me = model.chatMe ?: return@launch
                        model.endToEnd()!!.send(me, room.id, said, root)
                    } else {
                        model.client!!.say(said, room.id, root)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: cc.ortus.kit.Queued) {
                    // Queued offline: it goes by itself.
                    note = model.queuedText()
                } catch (e: Throwable) {
                    // Not sent (in a sealed room, never in the clear): the words come back.
                    text = said
                    note = model.say(e)
                }
                load()
            } }, Modifier.size(48.dp).testTag("sendChat"), enabled = text.isNotBlank(),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Accent, contentColor = Background, disabledContainerColor = Surface2, disabledContentColor = Muted)) {
                Icon(OrtusIcons.Send, contentDescription = sendLabel)
            }
        }
    }
}

/** One message: others' on the leading side with their name and time, one's own as a bubble on the trailing side. */
@Composable
private fun Message(model: Model, m: ChatMessage, name: String, mine: Boolean, body: String?, cannot: String, fromBackup: String?, sealed: Boolean,
                    thread: (() -> Unit)?, open: (Place) -> Unit) {
    val content: @Composable () -> Unit = {
        if (body != null) {
            if (body.isNotEmpty()) Text(body, color = Text1, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier
                .clip(RoundedCornerShape(16.dp, 16.dp, if (mine) 4.dp else 16.dp, if (mine) 16.dp else 4.dp))
                .background(if (mine) OwnBubble else Bubble).padding(horizontal = 14.dp, vertical = 10.dp).testTag("opened"))
        } else Text(cannot, color = Muted, fontSize = 14.sp, modifier = Modifier.testTag("cannotOpen"))
        // Its room key came from the backup, not from the sender.
        fromBackup?.let { Text(it, color = Muted, fontSize = 12.sp, modifier = Modifier.testTag("fromBackup")) }
        if (!sealed) m.file?.let { FileInMessage(model, it, open) }
    }
    val link: @Composable () -> Unit = {
        thread?.let { go ->
            val n = m.replies ?: 0
            TextButton(go, Modifier.heightIn(min = 48.dp).testTag("thread-${m.id}")) {
                Text(if (n > 0) stringResource(R.string.chat_replies, n) else stringResource(R.string.chat_replyInThread), fontSize = 13.sp)
            }
        }
    }
    if (mine) {
        val you = stringResource(R.string.chat_you)
        Column(Modifier.fillMaxWidth().padding(start = 48.dp).semantics { contentDescription = you }.testTag("own"), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            content()
            Text(time(m.at), color = Muted, fontSize = 12.sp)
            link()
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(end = 40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.clearAndSetSemantics { }) { Initials(name, Accent, size = 32) }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("$name · ${time(m.at)}", color = Muted, fontSize = 12.sp)
                content()
                link()
            }
        }
    }
}

/**
 * A Drive file in a message: a picture as its thumbnail with its name and
 * size, anything else as a row with its kind, name and size. Opens the file.
 */
@Composable
private fun FileInMessage(model: Model, file: ChatFile, open: (Place) -> Unit) {
    val context = LocalContext.current
    var image by remember(file.id) { mutableStateOf<ImageBitmap?>(null) }
    var size by remember(file.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(file.id) {
        val c = model.client ?: return@LaunchedEffect
        runCatching { c.item(file.id) }.onSuccess { size = it.size }
        if (file.isImage) runCatching { c.thumbnail(file.id) }.getOrNull()?.let { bytes ->
            image = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
        }
    }
    val sized = size?.let { android.text.format.Formatter.formatShortFileSize(context, it) }
    val caption = file.name + (sized?.let { " · $it" } ?: "")
    val picture = file.isImage && image != null
    val label = if (picture) stringResource(R.string.chat_picture, caption) else caption
    val go = { open(Place.Share(DriveItem(file.id, file.name, "file", size = size, mime = file.mime))) }
    val shape = RoundedCornerShape(14.dp)
    val modifier = Modifier.testTag(if (picture) "fileImage" else "fileRow").clip(shape).clickable(role = Role.Button, onClick = go)
        .clearAndSetSemantics { contentDescription = label }
    if (picture) {
        Column(modifier.width(240.dp).background(FileTile).border(1.dp, FileEdge, shape)) {
            Image(image!!, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(150.dp))
            Text(caption, color = Text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp))
        }
    } else {
        Row(modifier.background(Bubble).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(FileTile), contentAlignment = Alignment.Center) {
                if (file.badge.isEmpty()) Icon(OrtusIcons.Doc, contentDescription = null, tint = Accent, modifier = Modifier.size(18.dp))
                else Text(file.badge, color = Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            Column {
                Text(file.name, color = Text1, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                sized?.let { Text(it, color = Muted, fontSize = 12.sp) }
            }
        }
    }
}
