package cc.ortus.app

import android.Manifest
import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import cc.ortus.kit.CallClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import cc.ortus.kit.Room
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/**
 * MobileCall: a room's call, natively (libwebrtc), on the same media server
 * as the web client. The title with the time in the call and how many are
 * in it; whoever speaks large (from the audio levels; a tap on someone in
 * the strip shows them instead), oneself small, the others in a strip;
 * Mute, Camera, Speaker, Flip and Leave on glass. The screen stays on
 * while the call lasts; leaving closes it on the server at once.
 */
@Composable
fun CallScreen(model: Model, room: Room, title: String, close: () -> Unit) {
    val client = model.client ?: return close()
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(false) }
    var noMic by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        noMic = granted[Manifest.permission.RECORD_AUDIO] == false
        allowed = true
    }
    LaunchedEffect(Unit) { ask.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }
    val activity = context as? MainActivity
    Column(Modifier.fillMaxSize().background(CallGround).testTag("call")) {
        if (!allowed) {
            if (activity?.pip != true) Text(title, fontWeight = FontWeight.SemiBold, color = Text1, fontSize = 17.sp, modifier = Modifier.padding(20.dp))
            return@Column
        }
        if (noMic) {
            // Nobody would hear them: say so, and where to allow it.
            Column(Modifier.fillMaxWidth().padding(24.dp).testTag("noMic"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = Text1, fontSize = 17.sp)
                Text(stringResource(R.string.call_noMic), color = Text1)
                Button({
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
                }) { Text(stringResource(R.string.call_openSettings)) }
                TextButton(close) { Text(stringResource(R.string.call_hangUp)) }
            }
            return@Column
        }
        val call = remember { NativeCall(context, client, room.id) }
        DisposableEffect(Unit) {
            val window = (context as? Activity)?.window
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.inCall = true
            call.start()
            onDispose {
                activity?.inCall = false
                call.end()
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        // The small window: only the others' video.
        if (activity?.pip == true) {
            Box(Modifier.fillMaxSize()) {
                call.remotes.firstOrNull { it.video != null }?.let { Tile(it.name, it.video, mirror = false, Modifier.fillMaxSize()) }
                    ?: Text(call.remotes.firstOrNull()?.name ?: title, color = Text1, modifier = Modifier.align(Alignment.Center))
            }
            return@Column
        }
        // Someone tapped in the strip, shown large instead of whoever speaks.
        var pinned by remember { mutableStateOf<String?>(null) }
        val large = call.remotes.firstOrNull { it.session == pinned } ?: call.remotes.firstOrNull { it.session == call.talking } ?: call.remotes.firstOrNull()
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // "Client review" and "24:18 · 6 people".
            Column(Modifier.padding(top = 8.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = Text1, fontSize = 17.sp, maxLines = 2, modifier = Modifier.semantics { heading() }.testTag("callTitle"))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    call.startedAt?.let { started ->
                        val now = ticking()
                        Text(CallClock.elapsed((now - started) / 1000), color = Text2, fontSize = 13.sp, modifier = Modifier.testTag("callElapsed"))
                        Text("·", color = Text2, fontSize = 13.sp)
                    }
                    Text(pluralStringResource(R.plurals.people_count, call.people, call.people), color = Text2, fontSize = 13.sp, modifier = Modifier.testTag("callPeople"))
                }
                val state = when {
                    call.connected -> R.string.call_connected
                    call.answered -> R.string.call_connecting
                    else -> R.string.call_joining
                }
                Text(stringResource(state), color = Muted, fontSize = 12.sp, modifier = Modifier.testTag(if (call.answered) "answered" else "joining"))
            }
            call.error?.let { Text(it, color = Red, fontSize = 13.sp, modifier = Modifier.testTag("callError")) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (large != null) {
                    val speaking = call.remotes.size > 1 && large.session == call.talking
                    val label = if (speaking) stringResource(R.string.call_speaking, large.name) else large.name
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)).background(CallTile)
                        .then(if (speaking) Modifier.border(2.dp, Accent, RoundedCornerShape(24.dp)) else Modifier)
                        .semantics { contentDescription = label }.testTag("speakerTile"), contentAlignment = Alignment.Center) {
                        if (large.video != null) Tile(large.name, large.video, mirror = false, Modifier.fillMaxSize())
                        else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Box(Modifier.size(112.dp).clip(CircleShape).background(OwnBubble), contentAlignment = Alignment.Center) {
                                Text(initials(large.name), color = AccentText, fontSize = 38.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Text(large.name, color = Text1, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)).background(CallTile), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.call_alone), color = Muted)
                    }
                }
                // Oneself, small: the camera, or one's initials when it is off.
                val you = stringResource(R.string.call_you)
                Box(Modifier.align(Alignment.BottomEnd).padding(12.dp).size(96.dp, 116.dp).clip(RoundedCornerShape(16.dp)).background(Surface2)
                    .border(1.dp, CallEdge, RoundedCornerShape(16.dp)).semantics(mergeDescendants = true) { contentDescription = you }.testTag("selfView"),
                    contentAlignment = Alignment.Center) {
                    val local = call.local
                    if (local != null && call.camera) Tile(null, local, mirror = true, Modifier.fillMaxSize())
                    else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(Accent.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
                            Icon(OrtusIcons.Person, contentDescription = null, tint = Accent)
                        }
                        Text(you, color = Text2, fontSize = 12.sp)
                    }
                }
            }
            // The others: two by name, then how many more.
            val others = call.remotes.filter { it.session != large?.session }
            if (others.isNotEmpty()) {
                val (shown, more) = CallClock.strip(others)
                Row(Modifier.fillMaxWidth().testTag("callStrip"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    shown.forEach { r ->
                        val show = stringResource(R.string.call_showLarge, r.name)
                        Row(Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(CallStrip)
                            .clickable(role = Role.Button, onClickLabel = show) { pinned = r.session }.semantics { contentDescription = show },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                            Box(Modifier.size(28.dp).clip(CircleShape).background(Accent.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
                                Text(initials(r.name), color = Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Text(r.name.substringBefore(' '), color = Text1, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                    if (more > 0) Box(Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(CallStrip), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.call_more, more), color = Text2, fontSize = 13.sp)
                    }
                }
            }
        }
        // Mute, Camera, Speaker, Flip and Leave, on glass.
        val shape = RoundedCornerShape(28.dp)
        Row(Modifier.fillMaxWidth().padding(12.dp).clip(shape).background(Glass).border(1.dp, GlassEdge, shape).padding(vertical = 14.dp, horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Control(if (call.muted) OrtusIcons.MicOff else OrtusIcons.Mic, if (call.muted) R.string.call_unmute else R.string.call_mute, call.muted, "mute") { call.toggleMute() }
            Control(if (call.camera) OrtusIcons.Video else OrtusIcons.VideoOff, if (call.camera) R.string.call_cameraOff else R.string.call_cameraOn, !call.camera, "camera") { call.toggleCamera() }
            Control(OrtusIcons.Speaker, if (call.speaker) R.string.call_earpiece else R.string.call_speaker, call.speaker, "speaker") { call.toggleSpeaker() }
            if (call.camera) Control(OrtusIcons.Flip, R.string.call_flip, false, "flip") { call.flipCamera() }
            val leave = stringResource(R.string.call_hangUp)
            FilledIconButton(close, Modifier.size(56.dp).testTag("hangUp").semantics { contentDescription = leave },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Red)) {
                Icon(OrtusIcons.HangUp, contentDescription = null, tint = Background)
            }
        }
    }
}

/** A round control (56 dp): its icon, its name for TalkBack, and whether it is on. */
@Composable
private fun Control(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, on: Boolean, tag: String, action: () -> Unit) {
    val text = stringResource(label)
    FilledIconButton(action, Modifier.size(56.dp).testTag(tag).semantics { contentDescription = text; selected = on },
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (on) Text1 else CallControl)) {
        Icon(icon, contentDescription = null, tint = if (on) Background else Text1)
    }
}

/** One person's video, or their name when they show none. */
@Composable
private fun Tile(name: String?, track: VideoTrack?, mirror: Boolean, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(CallTile), contentAlignment = Alignment.Center) {
        // A new track (the camera after the screen's) needs a new renderer.
        if (track != null) key(track) {
            AndroidView(
                factory = { c ->
                    SurfaceViewRenderer(c).apply {
                        init(NativeCall.egl.eglBaseContext, null)
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                        setMirror(mirror)
                        track.addSink(this)
                    }
                },
                onRelease = { v -> runCatching { track.removeSink(v) }; runCatching { v.release() } },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (name != null) {
            Text(name, color = Text1, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(if (track != null) Alignment.BottomStart else Alignment.Center).padding(8.dp))
        }
    }
}
