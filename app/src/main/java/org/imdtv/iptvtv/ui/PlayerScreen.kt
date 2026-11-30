package org.imdtv.iptvtv.ui

import org.imdtv.iptvtv.ui.hasCatchUp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.viewinterop.AndroidView
import android.view.ViewGroup
import androidx.core.view.updateLayoutParams
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import org.imdtv.iptvtv.data.settings.VideoAspect
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.player.PlayerManager
import androidx.tv.material3.Text
import org.imdtv.iptvtv.ui.live.LiveOverlay
import org.imdtv.iptvtv.ui.live.LiveViewModel

private val OK = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

/**
 * Full-screen playback. OK opens the OSD (PlayerOsd: Record, Stop, Play/Pause, Guide, Multiview; Back or 5 s without a
 * key closes it). Down on its buttons opens the full panel it replaced on OK: live, the info overlay (recent channels,
 * Settings, Restart); VOD, the player's own controls (subtitles, tracks). So does Info or Menu while it's closed.
 * Live also zaps with Up/Down (or Left/Right).
 */
@Composable
fun PlayerScreen(player: PlayerManager, title: String, liveVm: LiveViewModel? = null, onGuide: () -> Unit = {}, showClock: Boolean = false,
                 aspect: VideoAspect = VideoAspect.AUTO, onStop: () -> Unit = {}, recordingOn: Boolean = false) {
    val live = liveVm != null
    val context = androidx.compose.ui.platform.LocalContext.current
    val zapLeftRight = liveVm?.settings?.collectAsState()?.value?.zapLeftRight == true
    val focused = liveVm?.focused?.collectAsState()?.value
    val name = focused?.displayName(liveVm.strip.collectAsState().value) ?: title
    // Kept with the channel it is for: a stream that fails inside play() reports before a zap's effects run.
    var failure by remember { mutableStateOf<Pair<Long?, String>?>(null) }
    val shownName by androidx.compose.runtime.rememberUpdatedState(if (live) name else title) // the zapped-to channel, not the first
    // The view model's value, not the composed one: a zap sets it, then plays, before the next recomposition.
    LaunchedEffect(Unit) { player.errors.collect { failure = liveVm?.focused?.value?.id to context.getString(R.string.live_err_cant_play, shownName, org.imdtv.iptvtv.player.playErrorText(context, it)) } }
    val error = failure?.takeIf { it.first == focused?.id }?.second

    var overlay by remember { mutableStateOf(false) }
    var osd by remember { mutableStateOf(false) }
    var lastKey by remember { mutableLongStateOf(0L) }
    var menuOpen by remember { mutableStateOf(false) }
    var stopRecAsk by remember { mutableStateOf<Long?>(null) }
    var view by remember { mutableStateOf<PlayerView?>(null) }
    val held by player.liveHeld.collectAsState()
    var vodPaused by remember { mutableStateOf(false) }
    val keys = remember { FocusRequester() }
    val leftHeld = remember { BooleanArray(1) }
    val c = (context.applicationContext as org.imdtv.iptvtv.IptvApp).container
    fun notice(res: Int) { c.recordings.prompt.value = org.imdtv.iptvtv.recording.Prompt.Notice("", res = res) }
    BackHandler(enabled = overlay || osd) { overlay = false; osd = false }
    LaunchedEffect(overlay, osd, lastKey, menuOpen, stopRecAsk) {
        if (overlay) { if (!menuOpen) { delay(5_000); overlay = false } }
        else if (osd) { if (stopRecAsk == null) { delay(5_000); osd = false } }
        else { withFrameNanos { }; runCatching { keys.requestFocus() } }
    }
    val recordingOnChannel = liveVm?.recordingOnChannel?.collectAsState()?.value.orEmpty()

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { lastKey = System.nanoTime(); liveVm?.numberKey(it, true) == true },
    ) {
        // 16:9 / 4:3: the view is boxed to that shape and the picture stretched to fill it; Fill zooms and crops.
        val box = when (aspect) { VideoAspect.WIDE -> 16f / 9; VideoAspect.STANDARD -> 4f / 3; else -> null }
        AndroidView(
            factory = { ctx -> PlayerView(ctx).also {
                // VOD keeps the player's own controls (subtitles, tracks, speed), opened from the OSD (Down); OK is the OSD's.
                it.useController = !live
                it.controllerAutoShow = false
                it.setKeepContentOnPlayerReset(true) // live paused: the last frame stays
                if (!live) { insetControls(it); it.setShowSubtitleButton(true); it.hideController()
                    it.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> if (v != android.view.View.VISIBLE) runCatching { keys.requestFocus() } }) }
                player.attach(it)
                it.isFocusable = false
                view = it
            } },
            update = { it.resizeMode = when (aspect) {
                VideoAspect.AUTO -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                VideoAspect.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            } },
            onRelease = { player.detach(it) },
            modifier = if (box == null) Modifier.fillMaxSize() else Modifier.align(Alignment.Center).fillMaxHeight().aspectRatio(box, matchHeightConstraintsFirst = true),
        )
        // Key target while the OSD and panels are closed. OK opens on key-up, so the same press can't also click the TV guide card.
        Box(Modifier.fillMaxSize().focusRequester(keys).focusable().onKeyEvent { e ->
            if (overlay || osd) return@onKeyEvent false
            if (e.key == Key.Info || e.key == Key.Menu) {
                if (e.type == KeyEventType.KeyUp) { if (live) overlay = true else view?.let { it.showController(); it.requestFocus() } }
                return@onKeyEvent true
            }
            if (e.key == Key.MediaPlayPause || e.key == Key.MediaPlay || e.key == Key.MediaPause) {
                if (e.type == KeyEventType.KeyDown) { if (live) { if (held) player.rejoinLive() else player.holdLive() } else { val p = player.player; p.playWhenReady = !p.playWhenReady; vodPaused = !p.playWhenReady } }
                return@onKeyEvent true
            }
            if (liveVm == null) {
                // VOD: OK or an arrow opens the OSD.
                if (e.key in OK || e.key == Key.DirectionLeft || e.key == Key.DirectionRight || e.key == Key.DirectionUp || e.key == Key.DirectionDown) {
                    if (e.type == KeyEventType.KeyUp) { vodPaused = !player.player.playWhenReady; osd = true }
                    return@onKeyEvent true
                }
                return@onKeyEvent false
            }
            run {
                when {
                    // A parental-locked channel: OK asks for the PIN again instead of opening the OSD.
                    e.key in OK -> { if (e.type == KeyEventType.KeyUp) liveVm.lockedChannel.value?.let { liveVm.preview(it) } ?: run { osd = true }; true }
                    // Catch-up channel: Left acts on key-up, and held it jumps 30 s back into catch-up of the programme on now.
                    e.key == Key.DirectionLeft && focused?.hasCatchUp == true -> {
                        if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 0) { if (!leftHeld[0]) { leftHeld[0] = true; liveVm.jumpBack(focused) } }
                        else if (e.type == KeyEventType.KeyUp) {
                            if (!leftHeld[0]) zapDelta(e.key, zapLeftRight)?.let(liveVm::zapBy) ?: zapDelta(e.key, !zapLeftRight)?.let(liveVm::toPreviousChannel)
                            leftHeld[0] = false
                        }
                        true
                    }
                    // The other pair of arrows steps through the channels watched before (Playback › View Previous Channel With).
                    zapDelta(e.key, !zapLeftRight) != null -> { if (e.type == KeyEventType.KeyDown) zapDelta(e.key, !zapLeftRight)?.let(liveVm::toPreviousChannel); true }
                    zapDelta(e.key, zapLeftRight) != null -> { if (e.type == KeyEventType.KeyDown) zapDelta(e.key, zapLeftRight)?.let(liveVm::zapBy); true }
                    // The remote's Channel Up/Down zap whatever the arrow setting (Up = next channel).
                    e.key == Key.ChannelUp || e.key == Key.ChannelDown -> { if (e.type == KeyEventType.KeyDown) liveVm.zapBy(if (e.key == Key.ChannelUp) 1 else -1); true }
                    else -> false
                }
            }
        })
        if (liveVm != null && overlay) LiveOverlay(liveVm, onGuide = onGuide, onPick = { liveVm.switchTo(it); overlay = false }, onMenuOpen = { menuOpen = it })
        if (osd) {
            val ch = focused
            val strip = liveVm?.strip?.collectAsState()?.value.orEmpty()
            val progs = liveVm?.programmes?.collectAsState()?.value
            val recentProgs = liveVm?.recentProgrammes?.collectAsState()?.value
            val now = liveVm?.now?.collectAsState()?.value ?: System.currentTimeMillis()
            val cur = ch?.let { (progs?.get(it.id) ?: recentProgs?.get(it.id)).orEmpty().firstOrNull { p -> p.start <= now && now < p.stop } }
            val formats by player.formats.collectAsState()
            val recId = ch?.let { recordingOnChannel[it.id] }
            val info = org.imdtv.iptvtv.ui.live.OsdInfo(
                channel = ch?.takeIf { live }, logoSource = liveVm?.logoSource?.collectAsState()?.value.orEmpty(),
                title = if (live) cur?.title ?: ch?.displayName(strip) ?: title else title,
                episode = cur?.let { p -> if (p.season != null && p.episode != null) androidx.compose.ui.res.stringResource(R.string.osd_se, p.season, p.episode) else org.imdtv.iptvtv.ui.live.episodeLabel(p) },
                badges = listOfNotNull(cur?.ageRating?.toString()) + org.imdtv.iptvtv.player.badges(formats),
                programme = cur, live = live, recording = recId != null, recordButton = live && recordingOn && ch != null,
                paused = if (live) held else vodPaused,
            )
            org.imdtv.iptvtv.ui.live.PlayerOsd(info, position = { player.player.currentPosition to player.player.duration }, actions = org.imdtv.iptvtv.ui.live.OsdActions(
                onRecord = { if (recId != null) stopRecAsk = recId else if (ch != null) liveVm.recordNow(ch) },
                onStop = { osd = false; if (live) player.stop(); onStop() },
                onPlayPause = {
                    if (live) { if (held) { player.rejoinLive(); notice(R.string.osd_resuming_live) } else player.holdLive() }
                    else { val p = player.player; p.playWhenReady = !p.playWhenReady; vodPaused = !p.playWhenReady }
                },
                onGuide = { osd = false; onGuide() },
                onMultiview = { notice(R.string.osd_multiview_soon) },
                onSeek = { d -> val p = player.player; if (p.isCurrentMediaItemSeekable) p.seekTo((p.currentPosition + d).coerceIn(0, maxOf(0, p.duration))) },
                onMore = { osd = false; if (live) overlay = true else view?.let { it.showController(); it.requestFocus() } },
                onClose = { osd = false },
            ))
            stopRecAsk?.let { id ->
                org.imdtv.iptvtv.ui.ContextMenu(androidx.compose.ui.res.stringResource(R.string.osd_stop_rec_q), listOf(
                    androidx.compose.ui.res.stringResource(R.string.live_menu_stop_recording) to { liveVm?.stopRecording(id); stopRecAsk = null },
                    androidx.compose.ui.res.stringResource(R.string.live_menu_keep_it) to { stopRecAsk = null },
                )) { stopRecAsk = null }
            }
        }
        if (held && !osd) Text(androidx.compose.ui.res.stringResource(R.string.osd_live_paused), fontSize = 14.sp, color = Color.White,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 27.dp, end = 48.dp).background(Color(0x99000000), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 4.dp))
        if (player.buffering.collectAsState().value && error == null) Spinner(Modifier.align(Alignment.Center), size = 40.dp)
        if (showClock) PlayerClock(Modifier.align(Alignment.TopEnd).padding(top = 27.dp, end = 48.dp))
        error?.let {
            Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center).background(Color(0xCC000000)).padding(24.dp))
        }
        liveVm?.lockedChannel?.collectAsState()?.value?.let { ch ->
            val app = liveVm.settings.collectAsState().value.unlockFor == org.imdtv.iptvtv.data.parental.UnlockFor.APP
            Text(androidx.compose.ui.res.stringResource(org.imdtv.iptvtv.R.string.live_parental_locked, ch.displayName(liveVm.strip.collectAsState().value)) +
                (if (app) "\n" + androidx.compose.ui.res.stringResource(org.imdtv.iptvtv.R.string.live_parental_locked_app) else "") +
                "\n" + androidx.compose.ui.res.stringResource(org.imdtv.iptvtv.R.string.live_parental_locked_ok),
                color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).background(Color(0xCC000000), androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(24.dp))
        }
    }
}

/** Its own composable, so the minute tick recomposes only this Text. */
@Composable
private fun PlayerClock(modifier: Modifier) {
    val now by androidx.compose.runtime.produceState(System.currentTimeMillis()) {
        while (true) { delay(60_000 - System.currentTimeMillis() % 60_000); value = System.currentTimeMillis() }
    }
    Text(clockTime(now), fontSize = 14.sp, color = Color.White,
        modifier = modifier.background(Color(0x99000000), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 4.dp))
}

/** Moves the controller's bottom bar (cog, time) and time bar into the TV-safe area; the dark backdrop stays full-screen. */
private fun insetControls(view: PlayerView) {
    val d = view.resources.displayMetrics.density
    val side = (48 * d).toInt(); val bottom = (27 * d).toInt()
    listOf(androidx.media3.ui.R.id.exo_bottom_bar, androidx.media3.ui.R.id.exo_progress).forEach { id ->
        view.findViewById<android.view.View>(id)?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            leftMargin += side; rightMargin += side; bottomMargin += bottom
        }
    }
}

/** When the controls hide with focus on one of their buttons (subtitles, cog), Android drops focus and the D-pad goes
 *  nowhere; hand it back to the player view so the next key shows the controls again. */
fun keepFocusWhenControlsHide(view: PlayerView) {
    view.isFocusable = true
    view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
        if (v != android.view.View.VISIBLE && !view.isFocused) view.requestFocus()
    })
}

/** Full screen zap keys: Up/Down, or Left/Right (Left = previous) by the setting; null for any other key. */
fun zapDelta(key: Key, leftRight: Boolean): Int? = when {
    leftRight -> when (key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> null }
    else -> when (key) { Key.DirectionUp -> -1; Key.DirectionDown -> 1; else -> null }
}
