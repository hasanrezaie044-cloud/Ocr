package ir.atieh.formocr.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas

/**
 * The v5 visual language, in one file.
 *
 * Rules the old screens broke and these components enforce:
 *
 *  * a screen is a **scroll** with [FormOcrSpacing.navInset] at the bottom, not a
 *    fixed column that gets clipped;
 *  * the floating nav is drawn by the host, so content never sits under it;
 *  * a tinted tile is flat (pastel, no shadow), a card is white with a hairline;
 *  * every icon-only control has a [contentDescription] and a 48dp touch target.
 */

/** Soft colour haze behind a light screen; invisible in the dark theme. */
@Composable
fun HazeBackground(dark: Boolean) {
    if (dark) return
    Canvas(Modifier.fillMaxSize()) {
        drawRect(
            Brush.radialGradient(
                colors = listOf(FormOcrColors.hazeMint, Color.Transparent),
                center = Offset(size.width * 0.92f, size.height * 0.04f),
                radius = size.width * 0.95f
            )
        )
        drawRect(
            Brush.radialGradient(
                colors = listOf(FormOcrColors.hazePeach, Color.Transparent),
                center = Offset(size.width * 0.02f, size.height * 0.16f),
                radius = size.width * 0.75f
            )
        )
        drawRect(
            Brush.radialGradient(
                colors = listOf(FormOcrColors.hazeLilac, Color.Transparent),
                center = Offset(size.width * 0.35f, size.height * 0.62f),
                radius = size.width * 0.85f
            )
        )
    }
}

/** 40dp frosted circle: the standard icon-only control of the app bar. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onBackground,
    size: Dp = 40.dp
) {
    val dark = MaterialTheme.colorScheme.background.luminanceIsDark()
    Surface(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClickLabel = contentDescription, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        shape = CircleShape,
        color = if (dark) Color(0x1FFFFFFF) else Color(0xF2FFFFFF),
        border = BorderStroke(1.dp, if (dark) Color(0x1AFFFFFF) else FormOcrColors.hairline)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.46f))
        }
    }
}

private fun Color.luminanceIsDark(): Boolean {
    val l = 0.2126f * red + 0.7152f * green + 0.0722f * blue
    return l < 0.35f
}

/** Flat pastel tile. One colour, one big number, no shadow. */
@Composable
fun BentoTile(
    modifier: Modifier = Modifier,
    tint: Color,
    icon: ImageVector? = null,
    value: String? = null,
    label: String? = null,
    sub: String? = null,
    valueColor: Color = MaterialTheme.colorScheme.onBackground,
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(FormOcrRadius.cardSmall)
    Column(
        modifier = modifier
            .clip(shape)
            .background(tint)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (label != null) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (icon != null) Icon(icon, contentDescription = null, tint = valueColor, modifier = Modifier.size(20.dp))
        }
        if (value != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                value,
                style = MaterialTheme.typography.headlineMedium,
                color = valueColor,
                maxLines = 1
            )
        }
        if (sub != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                sub,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** The three-number strip that floats on the hero in the previews. */
@Composable
fun StatStrip(modifier: Modifier = Modifier, items: List<Triple<String, String, Color>>) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(FormOcrRadius.cardSmall),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, FormOcrColors.hairline),
        shadowElevation = 6.dp
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            items.forEachIndexed { i, (value, label, color) ->
                if (i > 0) {
                    Box(
                        Modifier
                            .padding(horizontal = 10.dp)
                            .width(1.dp)
                            .height(40.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant)
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(value, style = MaterialTheme.typography.headlineSmall, color = color, maxLines = 1)
                    Text(
                        label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Lime pill: the one primary action on a screen. */
@Composable
fun PrimaryPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    container: Color = FormOcrColors.lime,
    content: Color = FormOcrColors.limeInk,
    height: Dp = 56.dp
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(height / 2),
        color = if (enabled) container else container.copy(alpha = 0.4f)
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, style = MaterialTheme.typography.titleSmall, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Section header: 16sp bold, optional count pill and a text action. */
@Composable
fun SectionRow(
    title: String,
    modifier: Modifier = Modifier,
    count: String? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (count != null) {
            Spacer(Modifier.width(8.dp))
            Tag(count, MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceVariant)
        }
        if (action != null) {
            Spacer(Modifier.width(10.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    action,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .clickable(enabled = onAction != null) { onAction?.invoke() }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

/** A small rounded label. */
@Composable
fun Tag(text: String, tint: Color, background: Color) {
    Surface(shape = RoundedCornerShape(50), color = background) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

enum class StateKind { Loading, Success, Error, Empty }

/** The four standard states, so no screen ever shows a blank page. */
@Composable
fun StateBlock(
    kind: StateKind,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    progress: Float? = null
) {
    val accent = when (kind) {
        StateKind.Success -> MaterialTheme.colorScheme.primary
        StateKind.Error -> MaterialTheme.colorScheme.error
        StateKind.Loading -> MaterialTheme.colorScheme.primary
        StateKind.Empty -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val tint = when (kind) {
        StateKind.Success -> MaterialTheme.colorScheme.primaryContainer
        StateKind.Error -> MaterialTheme.colorScheme.errorContainer
        StateKind.Loading -> MaterialTheme.colorScheme.primaryContainer
        StateKind.Empty -> MaterialTheme.colorScheme.surfaceVariant
    }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (kind == StateKind.Loading && progress != null) {
            val pct = progress
            Box(Modifier.size(74.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { pct },
                    modifier = Modifier.size(74.dp),
                    strokeWidth = 6.dp,
                    color = accent,
                    trackColor = MaterialTheme.colorScheme.outlineVariant
                )
                Text("${(pct * 100).toInt()}٪", style = MaterialTheme.typography.titleSmall)
            }
        } else {
            Surface(shape = CircleShape, color = tint, modifier = Modifier.size(64.dp)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val icon = when (kind) {
                        StateKind.Success -> Icons.Default.Check
                        StateKind.Error -> Icons.Default.Warning
                        StateKind.Loading -> Icons.Default.Refresh
                        StateKind.Empty -> Icons.Default.History
                    }
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(28.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp)
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(14.dp))
            PrimaryPill(actionLabel, onAction, modifier = Modifier.widthIn(max = 240.dp), height = 48.dp)
        }
    }
}

/** The floating dark capsule. Drawn by the host screen, above the content. */
@Composable
fun AppNavBar(
    items: List<Pair<String, ImageVector>>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            // Sit above the system navigation bar instead of under it: on a
            // three-button device the bar is ~48dp, which is more than the nav's
            // own 22dp margin.
            .navigationBarsPadding()
            .height(FormOcrSpacing.navHeight),
        shape = RoundedCornerShape(FormOcrSpacing.navHeight / 2),
        color = FormOcrColors.ink,
        shadowElevation = 12.dp
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, (label, icon) ->
                val active = i == selected
                Box(
                    Modifier
                        .weight(1f)
                        .height(FormOcrSpacing.navHeight - 16.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (active) FormOcrColors.lime else Color.Transparent)
                        .clickable(onClickLabel = label) { onSelect(i) }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center
                ) {
                    if (active) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, contentDescription = null, tint = FormOcrColors.limeInk, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                color = FormOcrColors.limeInk,
                                maxLines = 1
                            )
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(icon, contentDescription = null, tint = Color(0xFFDCE7E3), modifier = Modifier.size(21.dp))
                            Text(
                                label,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF93A8A2),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Bottom padding a scrolling screen needs so its last row clears both the floating
 * nav and the system navigation bar.
 *
 * The nav's own margin was accounted for by [FormOcrSpacing.navInset], but on a
 * phone with the three-button bar the *system* inset sits below it — the 1.13.0
 * screenshots show the last card sliding under the gesture bar.  One helper, used
 * by every screen, keeps the two from drifting apart again.
 */
/**
 * Top padding a screen needs so its header clears the status bar.
 *
 * The activity is edge-to-edge (a viewfinder must be), so every *paper* screen
 * has to inset itself.  Without this the title sat under the clock and the back
 * button — the 1.13.0 screenshot shows «تنظیمات» behind the status icons.
 */
@Composable
fun statusBarInset(): Dp =
    androidx.compose.foundation.layout.WindowInsets.statusBars
        .asPaddingValues()
        .calculateTopPadding()

@Composable
fun navContentInset(): Dp {
    val system = androidx.compose.foundation.layout.WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
    return FormOcrSpacing.navInset + system
}

/** Standard page padding for a scrolling screen whose host draws the nav. */
val ScreenInsets = PaddingValues(
    start = FormOcrSpacing.screen,
    end = FormOcrSpacing.screen,
    top = 8.dp,
    bottom = FormOcrSpacing.navInset
)
