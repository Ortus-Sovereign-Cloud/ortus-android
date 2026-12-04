package cc.ortus.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/*
 * The web's colours (dark only, as on the web): the one place they are
 * named. Kinds of things keep one colour each across the app: meetings
 * and links accent, focus lime, deadlines and warnings orange, rooms and
 * end-to-end teal, failures and leaving red. System fonts.
 */
val Background = Color(0xFF0A0B10)
val Surface = Color(0xFF11131A)
/** A raised control (a round button, a chip at rest). */
val Surface2 = Color(0xFF1D2130)
val Line = Color(0xFF1E2129)
val Text1 = Color(0xFFECEEF3)
val Text2 = Color(0xFFC3C8D4)
val Muted = Color(0xFF9198A8)
val Accent = Color(0xFF8EA2FF)
val Teal = Color(0xFF4FD1C5)
val Orange = Color(0xFFF5A35C)
val Lime = Color(0xFFC6F06B)
val Red = Color(0xFFFF7A6E)
/** Others' messages, and one's own. */
val Bubble = Color(0xFF171A24)
val OwnBubble = Color(0xFF2B3352)
/** The floating glass (tab bar, call controls) over the content, and its edge. */
val Glass = Color(0xFF1C1F2C).copy(alpha = 0.92f)
val GlassEdge = Color.White.copy(alpha = 0.08f)
/** Text on an accent tint (the open tab, the Join banner's time). */
val AccentText = Color(0xFFDFE5FF)
/** The Now line's time. */
val NowText = Color(0xFFFF9A90)
/** The Join banner's ground. */
val BannerGround = Color(0xFF16233A)
/** A file's or a picture's tile. */
val FileTile = Color(0xFF1B2236)
val FileEdge = Color(0xFF263150)
/** The call's own darker ground, its tiles and round controls. */
val CallGround = Color(0xFF07080C)
val CallTile = Color(0xFF151A2A)
val CallControl = Color(0xFF262A36)
val CallStrip = Color(0xFF151821)
val CallEdge = Color(0xFF333846)

/** An event's or a waiting thing's colour by its kind. */
fun kindColor(kind: String): Color = when (kind) {
    "focus", "task" -> Lime
    "deadline", "approval", "review" -> Orange
    "room", "mention" -> Teal
    "comments" -> Text2
    else -> Accent
}

@Composable
fun OrtusTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Accent, onPrimary = Background, secondary = Teal, onSecondary = Background,
        background = Background, onBackground = Text1, surface = Surface, onSurface = Text1,
        surfaceVariant = Surface2, onSurfaceVariant = Text2, outline = Line, error = Red, onError = Background,
        surfaceContainer = Surface, surfaceContainerHigh = Surface2, surfaceContainerHighest = Surface2,
    ),
    content = content,
)
