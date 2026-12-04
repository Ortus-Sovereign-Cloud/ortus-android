package cc.ortus.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ortus.kit.Highlight
import cc.ortus.kit.RecentSearches
import cc.ortus.kit.SearchHit
import cc.ortus.kit.SearchKind
import cc.ortus.kit.find
import cc.ortus.kit.path
import cc.ortus.kit.rooms
import cc.ortus.kit.webAddress
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The words found, lit in a text (the server's words, ignoring case and accents). */
fun highlighted(text: String, words: List<String>): AnnotatedString = buildAnnotatedString {
    append(text)
    for (r in Highlight.ranges(text, words)) addStyle(SpanStyle(background = Teal.copy(alpha = .2f)), r.first, r.last + 1)
}

/** What a kind of results is called (a group's heading, a chip). */
private val KIND_NAMES = mapOf(
    "all" to R.string.search_kind_all, "people" to R.string.search_kind_people, "files" to R.string.search_kind_files,
    "mail" to R.string.search_kind_mail, "rooms" to R.string.search_kind_rooms,
)

/** A group's heading: rooms, files, people, mail, else the app's own name. */
@Composable
private fun groupName(group: String): String = KIND_NAMES[group]?.let { stringResource(it) } ?: when (group) {
    "calendar" -> stringResource(R.string.app_calendar)
    "tasks" -> stringResource(R.string.app_tasks)
    "approvals" -> stringResource(R.string.app_approvals)
    "records" -> stringResource(R.string.app_records)
    else -> group.replaceFirstChar { it.titlecase() }
}

/** Search results in groups, each one opening its item; the words found lit. */
@Composable
fun SearchHits(hits: List<SearchHit>, words: List<String> = emptyList(), kind: SearchKind = SearchKind.All, pick: (SearchHit) -> Unit) = Column {
    kind.grouped(hits).forEach { (group, inGroup) ->
        SectionHeading(groupName(group))
        inGroup.forEach { h -> HitRow(h, group, words) { pick(h) } }
    }
}

@Composable
private fun HitRow(h: SearchHit, group: String, words: List<String>, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = pick).padding(vertical = 6.dp).testTag("hit"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // The leading tile is decoration: the row says what it is.
        Box(Modifier.clearAndSetSemantics { }) {
            when (group) {
                "rooms" -> Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Teal.copy(alpha = .16f)), contentAlignment = Alignment.Center) {
                    Text("#", color = Teal, fontWeight = FontWeight.SemiBold)
                }
                "files" -> Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(FileTile), contentAlignment = Alignment.Center) {
                    val badge = h.title.substringAfterLast('.', "").take(4).uppercase().ifEmpty { if (h.app == "docs") "DOC" else "" }
                    if (badge.isEmpty()) Icon(OrtusIcons.Doc, contentDescription = null, tint = Accent, modifier = Modifier.size(18.dp))
                    else Text(badge, color = Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                "people", "mail" -> Initials(h.meta?.from?.takeIf { group == "mail" } ?: h.title, Accent, size = 36)
                else -> Box(Modifier.size(36.dp).clip(CircleShape).background(Surface2), contentAlignment = Alignment.Center) {
                    Icon(if (group == "calendar") OrtusIcons.Calendar else OrtusIcons.Search, contentDescription = null, tint = Text2, modifier = Modifier.size(18.dp))
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(highlighted(h.title, words), color = Text1, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val under = h.snippet?.takeIf { it.isNotBlank() }
                ?: listOfNotNull(h.meta?.from?.takeIf { it.isNotBlank() }, h.at?.let { whenText(it) }?.takeIf { it.isNotEmpty() }).joinToString(" · ").takeIf { it.isNotEmpty() }
            under?.let { Text(highlighted(it, words), color = Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/**
 * Search, full screen: the field with Cancel, the kind chips (All,
 * People, Files, Mail, Rooms: by the app that found each result), the
 * results in groups with the words found lit, and the searches made on
 * this phone (the last eight, kept on the phone only) while the field is
 * empty. A result opens its item here, or its web page when the app has
 * no screen for it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(model: Model, open: (Place) -> Unit, cancel: () -> Unit) {
    val context = LocalContext.current
    val kept = remember { RecentSearches(java.io.File(context.noBackupFilesDir, "ortus-recent-searches.json")) }
    var words by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var kindId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("all") }
    val kind = SearchKind.entries.first { it.id == kindId }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var found by remember { mutableStateOf<List<String>>(emptyList()) }
    var failure by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf(kept.load()) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    fun go(h: SearchHit) = scope.launch {
        val c = model.client ?: return@launch
        recent = kept.add(words)
        place(h) { runCatching { c.rooms() }.getOrNull() }?.let(open) ?: openWeb(context, c.webAddress(h.path))
    }
    suspend fun search(typed: String) {
        if (typed.isBlank()) { hits = emptyList(); searched = false; failure = null; return }
        failure = model.loadList({ false }) {
            val answer = model.client!!.find(typed)
            hits = answer.results
            found = answer.words?.takeIf { it.isNotEmpty() } ?: Highlight.words(typed)
            searched = true
        }
    }
    // As one types (a moment after the last key), and again on coming back from a result.
    LaunchedEffect(words) {
        if (words.trim().length >= 2) delay(300)
        search(words)
    }
    LaunchedEffect(Unit) { if (words.isEmpty()) runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(words, { words = it }, Modifier.weight(1f).focusRequester(focus).testTag("searchWords"), singleLine = true, shape = RoundedCornerShape(12.dp),
                placeholder = { Text(stringResource(R.string.search_prompt), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(OrtusIcons.Search, contentDescription = null, tint = Muted) },
                trailingIcon = if (words.isEmpty()) null else ({
                    IconButton({ words = "" }, Modifier.testTag("clearWords")) { Icon(OrtusIcons.Close, contentDescription = stringResource(R.string.search_clear), tint = Muted) }
                }),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Accent, unfocusedBorderColor = Line, focusedContainerColor = Surface, unfocusedContainerColor = Surface),
                keyboardActions = KeyboardActions(onSearch = { recent = kept.add(words); scope.launch { search(words) } }),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
            TextButton(cancel, Modifier.heightIn(min = 48.dp).testTag("searchCancel")) { Text(stringResource(R.string.search_cancel), color = Accent, fontSize = 15.sp) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchKind.entries.forEach { k -> Pill(stringResource(KIND_NAMES.getValue(k.id)), k == kind, "kind-" + k.id) { kindId = k.id } }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            item { ListStatus(failure, searched && hits.none { kind.admits(it) }, R.string.search_none, PaddingValues(vertical = 12.dp)) { scope.launch { search(words) } } }
            kind.grouped(hits).forEach { (group, inGroup) ->
                item(key = "g-$group") { SectionHeading(groupName(group)) }
                items(inGroup, key = { "h-" + it.app + ":" + it.id }) { h -> HitRow(h, group, found) { go(h) } }
            }
            if (words.isBlank() && recent.isNotEmpty()) item {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionHeading(stringResource(R.string.search_recent), Modifier.weight(1f))
                        TextButton({ kept.clear(); recent = emptyList() }, Modifier.testTag("clearRecent")) { Text(stringResource(R.string.search_clear)) }
                    }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        recent.forEach { r ->
                            val shape = RoundedCornerShape(16.dp)
                            Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { words = r; recent = kept.add(r) }.testTag("recentSearch"), contentAlignment = Alignment.Center) {
                                Text(r, color = Text2, fontSize = 13.sp, modifier = Modifier.clip(shape).background(Surface).border(1.dp, Line, shape).padding(horizontal = 12.dp, vertical = 8.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
