package org.imdtv.iptvtv.ui.live

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.imdtv.iptvtv.data.settings.LogoKind
import org.imdtv.iptvtv.ui.ChannelLogo
import org.imdtv.iptvtv.ui.clockTime
import org.imdtv.iptvtv.ui.home.guideProgressBlue
import org.imdtv.iptvtv.ui.home.hm
import org.imdtv.iptvtv.ui.screenStartPadding

/** Multiview isn't built yet: the button shows "coming soon". Set [MULTIVIEW_BUTTON] false to hide it, [MULTIVIEW_READY] once it exists. */
const val MULTIVIEW_BUTTON = true
const val MULTIVIEW_READY = false

/** The OSD's buttons, left to right. */
enum class OsdButton(val labelRes: Int) { RECORD(R.string.osd_record), STOP(R.string.osd_stop), PLAY(R.string.osd_play), GUIDE(R.string.osd_guide), MULTIVIEW(R.string.osd_multiview) }

/** What the OSD shows: the channel (live), the title, the episode line, badges, and where playback is. */
class OsdInfo(
    val channel: ChannelEntity?, val logoSource: List<LogoKind>, val title: String, val episode: String?, val badges: List<String>,
    /** The programme on now (live), for the progress row. */ val programme: GuideProgramme?,
    val live: Boolean, val recording: Boolean, val recordButton: Boolean, val paused: Boolean,
)

/** The OSD's actions. [onMore]: the old full panel (live: recent channels, settings, restart; VOD: subtitles and tracks). */
class OsdActions(
    val onRecord: () -> Unit, val onStop: () -> Unit, val onPlayPause: () -> Unit, val onGuide: () -> Unit, val onMultiview: () -> Unit,
    val onSeek: (deltaMs: Long) -> Unit, val onMore: () -> Unit, val onClose: () -> Unit,
)

private val OK_KEYS = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

/**
 * The full-screen player's overlay: channel logo, title, episode line and badges top left; the progress row; the
 * button row (Record, Stop, Play/Pause, Guide, Multiview). One gradient, no blur. While it's open, the position and
 * time tick once a second ([position]); nothing runs while it's closed. Focus starts on Play/Pause.
 */
@Composable
fun PlayerOsd(info: OsdInfo, position: () -> Pair<Long, Long>, actions: OsdActions, modifier: Modifier = Modifier) {
    // Live: where the programme is (now on the channel's clock); VOD: position and length. Once a second, while shown.
    val tick by produceState(0L) { while (true) { value = System.currentTimeMillis(); delay(1_000 - System.currentTimeMillis() % 1_000) } }
    val (startText, fraction, leftMs) = remember(tick, info.programme, info.live) {
        if (info.live) info.programme?.let { p ->
            Triple(clockTime(p.start), ((tick - p.start).toFloat() / (p.stop - p.start)).coerceIn(0f, 1f), (p.stop - tick).coerceAtLeast(0))
        } ?: Triple("", 0f, -1L)
        else position().let { (pos, len) -> Triple(hms(pos), if (len > 0) (pos.toFloat() / len).coerceIn(0f, 1f) else 0f, if (len > 0) (len - pos).coerceAtLeast(0) else -1L) }
    }
    val buttons = OsdButton.entries.filter { (it != OsdButton.RECORD || info.recordButton) && (it != OsdButton.MULTIVIEW || MULTIVIEW_BUTTON) }
    val focus = remember { buttons.associateWith { FocusRequester() } }
    val barFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf<OsdButton?>(OsdButton.PLAY) }
    var onBar by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { focus.getValue(OsdButton.PLAY).requestFocus() } }

    Box(modifier.fillMaxSize().testTag("playerOsd").drawBehind {
        // Mostly from the bottom (a little from the left), fading out above the OSD block: the top of the picture stays clear.
        drawRect(Brush.verticalGradient(.4f to Color.Transparent, .68f to Color(0x99000000), 1f to Color(0xE6000000)))
        drawRect(Brush.horizontalGradient(0f to Color(0x59000000), .45f to Color.Transparent), Offset(0f, size.height * .4f), Size(size.width, size.height * .6f))
    }) {
        // One block anchored to the bottom; fixed gaps (OsdSpacing), so a missing line just makes it shorter.
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = OsdSpacing.bottom)) {
            Column(Modifier.padding(start = screenStartPadding).widthIn(max = 560.dp)) {
                info.channel?.let { ch ->
                    Box(Modifier.size(56.dp, 34.dp), contentAlignment = Alignment.CenterStart) {
                        ChannelLogo(ch, info.logoSource, Modifier.fillMaxSize(), fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(OsdSpacing.logoToTitle))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(info.title, fontSize = 24.sp * org.imdtv.iptvtv.ui.LocalTitleScale.current, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).testTag("osdTitle"))
                    if (info.recording) Text(stringResource(R.string.osd_rec), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White,
                        modifier = Modifier.background(REC_RED, RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 1.dp).testTag("osdRec"))
                }
                info.episode?.let { Text(it, fontSize = 16.sp, color = Color(0xCCFFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = OsdSpacing.titleToEpisode).testTag("osdEpisode")) }
                if (info.badges.isNotEmpty()) Row(Modifier.padding(top = OsdSpacing.toBadges), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    info.badges.forEach { b ->
                        Text(b, fontSize = 11.sp, color = Color(0xE6FFFFFF), maxLines = 1,
                            modifier = Modifier.border(1.dp, Color(0x99FFFFFF), RoundedCornerShape(2.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                    }
                }
            }
            Spacer(Modifier.height(OsdSpacing.infoToProgress))
            // Start time and "Xm left" on the same side margins as the block above (screenStartPadding).
            Row(Modifier.fillMaxWidth().padding(horizontal = screenStartPadding), verticalAlignment = Alignment.CenterVertically) {
                Text(startText, fontSize = 15.sp, color = Color.White, maxLines = 1, modifier = Modifier.width(76.dp))
                Box(Modifier.weight(1f).height(16.dp).focusRequester(barFocus)
                    .onFocusChanged { onBar = it.isFocused }
                    .onKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                        val held = e.nativeKeyEvent.repeatCount > 0
                        when (e.key) {
                            Key.DirectionLeft -> { actions.onSeek(if (held) -30_000 else -10_000); true }
                            Key.DirectionRight -> { actions.onSeek(if (held) 30_000 else 10_000); true }
                            Key.DirectionDown -> { runCatching { focus.getValue(OsdButton.PLAY).requestFocus() }; true }
                            else -> false
                        }
                    }.then(if (!info.live) Modifier.focusable() else Modifier).testTag("osdProgress")
                    .drawBehind {
                        val h = (if (onBar) 6.dp else 4.dp).toPx(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2, h / 2)
                        drawRoundRect(Color(0x33FFFFFF), Offset(0f, y), Size(size.width, h), r)
                        if (fraction > 0f) drawRoundRect(guideProgressBlue, Offset(0f, y), Size(size.width * fraction, h), r)
                        if (onBar) drawCircle(Color.White, 7.dp.toPx(), Offset(size.width * fraction, size.height / 2))
                    })
                Text(if (leftMs >= 0) stringResource(R.string.osd_left, hm(leftMs)) else "", fontSize = 15.sp, color = Color.White, maxLines = 1,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.width(96.dp))
            }
            Spacer(Modifier.height(OsdSpacing.progressToButtons))
            // Each button carries its own label slot under it (fixed height, drawn wider than the button without
            // widening it): the name shows under the focused one, so it follows focus and nothing moves.
            Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(OsdSpacing.buttonGap), verticalAlignment = Alignment.Top) {
                buttons.forEach { b ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        OsdCircle(b, info, focused == b, Modifier.focusRequester(focus.getValue(b)).onFocusChanged { if (it.isFocused) focused = b else if (focused == b) focused = null }
                            .onKeyEvent { e ->
                                if (e.type == KeyEventType.KeyUp && e.key in OK_KEYS) { when (b) {
                                    OsdButton.RECORD -> actions.onRecord(); OsdButton.STOP -> actions.onStop(); OsdButton.PLAY -> actions.onPlayPause()
                                    OsdButton.GUIDE -> actions.onGuide(); OsdButton.MULTIVIEW -> actions.onMultiview()
                                }; return@onKeyEvent true }
                                if (e.type != KeyEventType.KeyDown) return@onKeyEvent e.key in OK_KEYS
                                when (e.key) {
                                    Key.DirectionUp -> { if (!info.live) runCatching { barFocus.requestFocus() }; true }
                                    Key.DirectionDown -> { actions.onMore(); true }
                                    in OK_KEYS -> true
                                    else -> false
                                }
                            })
                        val shown by androidx.compose.animation.core.animateFloatAsState(if (focused == b) 1f else 0f, androidx.compose.animation.core.tween(150), label = "osdLabel")
                        Box(Modifier.padding(top = OsdSpacing.buttonToLabel).height(OsdSpacing.labelHeight).width(44.dp), contentAlignment = Alignment.TopCenter) {
                            if (shown > 0f) Text(stringResource(if (b == OsdButton.PLAY && !info.paused) R.string.osd_pause else b.labelRes), fontSize = 13.sp, color = Color.White, maxLines = 1,
                                softWrap = false, modifier = Modifier.wrapContentWidth(unbounded = true).graphicsLayer { alpha = shown }.testTag("osdLabel_${b.name}"))
                        }
                    }
                }
            }
        }
    }
}

/** The OSD's spacing, in one place: the block's gaps top to bottom and its distance from the bottom (inside the TV-safe area). */
object OsdSpacing {
    val logoToTitle = 8.dp
    val titleToEpisode = 4.dp
    val toBadges = 10.dp
    val infoToProgress = 24.dp
    val progressToButtons = 22.dp
    val buttonGap = 16.dp
    val buttonToLabel = 8.dp
    val labelHeight = 18.dp
    val bottom = 44.dp
}

private val REC_RED = Color(0xFFE53935)

@Composable
private fun OsdCircle(b: OsdButton, info: OsdInfo, focused: Boolean, modifier: Modifier) {
    val fg = if (focused) guideProgressBlue else Color.White
    Box(modifier.size(44.dp).graphicsLayer { val s = if (focused) 1.1f else 1f; scaleX = s; scaleY = s }.focusable().clip(CircleShape)
        .background(if (focused) Color(0x99000000) else Color(0x59000000))
        .then(if (focused) Modifier.border(2.dp, guideProgressBlue, CircleShape) else Modifier).testTag("osd_${b.name}"),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(20.dp)) {
            when (b) {
                OsdButton.RECORD -> if (info.recording) { drawCircle(REC_RED, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.5.dp.toPx())); drawCircle(REC_RED, size.minDimension / 4) }
                    else drawCircle(REC_RED, size.minDimension / 2 - 1.dp.toPx())
                OsdButton.STOP -> drawRect(fg, Offset(size.width * .2f, size.height * .2f), Size(size.width * .6f, size.height * .6f))
                OsdButton.PLAY -> if (info.paused) playIcon(fg) else { val w = size.width * .2f
                    drawRect(fg, Offset(size.width * .22f, size.height * .15f), Size(w, size.height * .7f)); drawRect(fg, Offset(size.width * .58f, size.height * .15f), Size(w, size.height * .7f)) }
                OsdButton.GUIDE -> for (i in 0 until 4) drawRect(fg, Offset(size.width * .12f, size.height * (.18f + i * .2f)), Size(size.width * .76f, 1.8.dp.toPx()))
                OsdButton.MULTIVIEW -> { val c = size.width * .36f; val g = size.width * .1f; val o = size.width * .09f
                    for (x in 0..1) for (y in 0..1) drawRect(fg, Offset(o + x * (c + g), o + y * (c + g)), Size(c, c)) }
            }
        }
    }
}

private fun DrawScope.playIcon(c: Color) = drawPath(Path().apply {
    moveTo(size.width * .28f, size.height * .15f); lineTo(size.width * .85f, size.height * .5f); lineTo(size.width * .28f, size.height * .85f); close()
}, c)

/** "1:02:05" or "12:05". */
fun hms(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
