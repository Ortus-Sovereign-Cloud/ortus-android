package cc.ortus.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ortus.kit.DriveItem
import cc.ortus.kit.HitTarget
import cc.ortus.kit.Rooms
import cc.ortus.kit.SearchHit
import cc.ortus.kit.target

/** One tab of the bar: its test id, its name (as the web names its apps) and its icon. */
data class TabItem(val id: String, val label: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector)

/**
 * The tabs: Mail, Chat, Calls, Calendar, More (Drive and the other apps
 * are under More). Push.tab numbers them the same way.
 */
val TABS = listOf(
    TabItem("mail", R.string.app_mail, OrtusIcons.Mail),
    TabItem("chat", R.string.app_chat, OrtusIcons.Chat),
    TabItem("calls", R.string.app_calls, OrtusIcons.Video),
    TabItem("calendar", R.string.app_calendar, OrtusIcons.Calendar),
    TabItem("more", R.string.tab_more, OrtusIcons.Dots),
)

/**
 * How much of a tab's first screen the floating bar (and what is just
 * above it) covers: lists end with this much room, so their last rows
 * scroll out from under the glass.
 */
val LocalBarSpace = androidx.compose.runtime.compositionLocalOf { 0.dp }

/** The floating glass tab bar (the board's): the open tab lit. */
@Composable
fun FloatingTabBar(tab: Int, select: (Int) -> Unit, modifier: Modifier = Modifier) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp)
    Row(
        modifier.fillMaxWidth()
            .shadow(20.dp, shape, ambientColor = androidx.compose.ui.graphics.Color.Black, spotColor = androidx.compose.ui.graphics.Color.Black)
            .clip(shape).background(Glass).border(1.dp, GlassEdge, shape)
            .padding(6.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        TABS.forEachIndexed { i, item ->
            val on = tab == i
            Column(
                Modifier.weight(1f).heightIn(min = 56.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                    .background(if (on) Accent.copy(alpha = .16f) else androidx.compose.ui.graphics.Color.Transparent)
                    .selectable(selected = on, role = androidx.compose.ui.semantics.Role.Tab) { select(i) }
                    .padding(vertical = 6.dp).testTag("tab-" + item.id),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(item.icon, contentDescription = null, tint = if (on) AccentText else Muted, modifier = Modifier.size(22.dp))
                Text(stringResource(item.label), color = if (on) AccentText else Muted, fontSize = 11.sp, maxLines = 1,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Search and the bell on every main screen, as the web's shell has them
 * (not only under More); the bell's badge is the unread count. Icons only:
 * a title here would repeat the section's own.
 */
@Composable
fun TopActions(unread: Int, search: () -> Unit, notifications: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        IconButton(search, Modifier.testTag("openSearch")) { Icon(OrtusIcons.Search, contentDescription = stringResource(R.string.search_title), tint = Text1) }
        val label = if (unread > 0) pluralStringResource(R.plurals.notify_unread, unread, unread) else stringResource(R.string.notify_title)
        IconButton(notifications, Modifier.testTag("openNotifications")) {
            BadgedBox(badge = {
                if (unread > 0) Badge { Text(if (unread > 99) "99+" else "$unread", fontSize = 11.sp, modifier = Modifier.testTag("unread")) }
            }) { Icon(OrtusIcons.Bell, contentDescription = label, tint = Text1) }
        }
    }
}

suspend fun place(h: SearchHit, rooms: suspend () -> Rooms?): Place? = place(h.target(), h.title, h.meta?.mime, rooms)

/**
 * A page of the installation's web app in a Custom Tab: the protocol's
 * session extra on a view intent (no browser library; a browser without
 * Custom Tabs opens it as a page).
 */
fun openWeb(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
    runCatching { context.startActivity(intent) }
}
